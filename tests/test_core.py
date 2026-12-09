import io
import json
import zipfile
from pathlib import Path
import numpy as np
import pytest
from PIL import Image
from fastapi.testclient import TestClient
from karesec.core import Store, Request, analyze, group_duplicates, build_posts, export_post
from karesec.engine import Engine
from karesec.photos import AccessBlocked, photo_url, image_url
from karesec.app import create_app


def picture(seed=1, size=(1000, 800)):
    arr = np.random.default_rng(seed).integers(30, 225, (80, 100, 3), dtype=np.uint8)
    im = Image.fromarray(arr).resize(size)
    out = io.BytesIO()
    im.save(out, 'JPEG')
    return out.getvalue()


class Adapter:
    def __init__(self, count=60, failure=None):
        self.count, self.failure, self.calls = count, failure, []
    def discover(self, request, stop):
        for i in range(self.count):
            if stop():
                return
            yield dict(id=str(i), source=f'https://photos.google.com/photo/test{i}', scope=f'album:{i%3}', taken=f'2026-11-{1+i%3:02d}')
    def download(self, item, detail=False):
        self.calls.append((item['id'], detail))
        if self.failure:
            raise AccessBlocked(self.failure, 'test failure')
        return picture(int(item['id']), (1000,800) if detail else (200,160))


def test_duplicate_grouping_and_transitivity(tmp_path):
    p = tmp_path/'a.jpg';p.write_bytes(picture())
    a = analyze(p)
    items = [dict(id=str(i), a=a) for i in range(3)]
    groups = group_duplicates(items)
    assert len(set(groups.values())) == 1
    p.write_bytes(picture(44))
    items.append(dict(id='different', a=analyze(p)))
    assert len(set(group_duplicates(items).values())) == 2


def test_budget_cache_resume_and_disjoint_posts(tmp_path):
    s=Store(tmp_path);a=Adapter();e=Engine(s,a)
    jid=s.new_job(Request(previews=30,details=7,style='dump'))
    e.run(jid)
    j=s.job(jid)
    assert j['status']=='done'
    assert j['previews']==30 and j['details']==7
    ids=[i for p in json.loads(j['posts']) for i in p['ids']]
    assert len(ids)==len(set(ids))
    calls=len(a.calls)
    e.run(jid)
    assert len(a.calls)==calls
    assert s.job(jid)['details']==7
    second=s.new_job(Request(previews=30,details=7,style='dump'))
    e.run(second)
    assert len(a.calls)==len(set(a.calls))  # New detail candidates are allowed, redownloads are not.
    assert sum(not detail for _,detail in a.calls)==30


def test_date_boundary_unknown_and_reversed(tmp_path):
    r=Request(start='2026-11-02',end='2026-11-02',previews=10,details=2)
    assert not r.allows(None)
    assert not r.allows('2026-11-01')
    assert not r.allows('2026-11-03')
    with pytest.raises(ValueError):Request(start='2026-12-01',end='2026-01-01')
    s=Store(tmp_path);jid=s.new_job(r);Engine(s,Adapter(12)).run(jid)
    assert s.job(jid)['previews']==4
    assert all(x['taken']=='2026-11-02' for x in Engine(s,None).items(jid))


@pytest.mark.parametrize('code',['forbidden','rate_limited','login_required','network'])
def test_failed_download_not_analyzed_and_resume(tmp_path,code):
    s=Store(tmp_path);a=Adapter(4,code);e=Engine(s,a)
    jid=s.new_job(Request(previews=4,details=2));e.run(jid)
    assert s.job(jid)['status']=='blocked' and s.job(jid)['error']==code
    assert s.job(jid)['previews']==0
    assert not s.candidate('0')['analysis']
    a.failure=None;e.run(jid)
    assert s.job(jid)['status']=='done' and s.job(jid)['previews']==4


def test_invalid_download_and_eviction(tmp_path):
    s=Store(tmp_path,cache_limit=len(picture())+10)
    for cid in ['a','b']:s.register(dict(id=cid,source='test',scope='test'))
    with pytest.raises(Exception):s.save_image('a','preview',b'not an image')
    assert not s.cached('a','preview')
    s.save_image('a','preview',picture())
    s.save_image('b','preview',picture())
    assert not s.cached('a','preview') and s.cached('b','preview')
    assert sum(p.stat().st_size for p in s.cache.glob('*.img'))<=s.limit


def test_export_order_crop_no_private_metadata(tmp_path):
    s=Store(tmp_path)
    for i in range(2):
        s.register(dict(id=str(i),source='private source',scope='test'))
        s.save_image(str(i),'detail',picture(i))
    data=export_post(s,dict(ids=['1','0'],crop='4:5'))
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        assert z.namelist()==['01.jpg','02.jpg','order.json']
        assert json.loads(z.read('order.json'))['files']==['01.jpg','02.jpg']
        with Image.open(io.BytesIO(z.read('01.jpg'))) as im:
            assert im.size==(640,800)
            assert not im.getexif()
    assert b'private source' not in data


def test_api_pin_order_security_and_restart(tmp_path):
    app=create_app(tmp_path,start_worker=False);s=app.state.store
    jid=s.new_job(Request(previews=6,details=6,style='dump'))
    Engine(s,Adapter(6)).run(jid)
    client=TestClient(app);headers={'x-karesec-token':app.state.token}
    assert client.post('/api/connect').status_code==403
    assert client.get('/',headers={'host':'evil.example'}).status_code==403
    assert client.post('/api/connect',headers=headers|{'origin':'https://evil.example'}).status_code==403
    post=json.loads(s.job(jid)['posts'])[0]
    cid=post['ids'][0]
    assert client.post('/api/feedback/'+cid,json={'pinned':True},headers=headers).status_code==200
    r=client.post(f'/api/jobs/{jid}/posts/0',json=dict(ids=post['ids'][1:],crop='original'),headers=headers)
    assert r.status_code==409
    rev=post['ids'][::-1]
    assert client.post(f'/api/jobs/{jid}/posts/0',json=dict(ids=rev,crop='4:5'),headers=headers).status_code==200
    assert json.loads(s.job(jid)['posts'])[0]['ids']==rev
    assert client.get(f'/api/jobs/{jid}/posts/0/export').status_code==200
    s.update(jid,status='running')
    create_app(tmp_path,start_worker=False)
    assert s.job(jid)['status']=='paused'


def test_cancel_then_resume(tmp_path):
    s=Store(tmp_path)
    class Cancelling(Adapter):
        def download(self,item,detail=False):
            if len(self.calls)==2:s.update(jid,status='cancelled')
            return super().download(item,detail)
    a=Cancelling(20);jid=s.new_job(Request(previews=10,details=3))
    Engine(s,a).run(jid)
    assert s.job(jid)['status']=='cancelled'
    before=s.job(jid)['previews']
    assert before<10
    b=Adapter(20);Engine(s,b).run(jid)
    assert s.job(jid)['previews']==10
    assert not any(cid in {'0','1','2'} and not detail for cid,detail in b.calls)


def test_url_guards():
    assert photo_url('https://photos.google.com/photo/abc')
    assert not photo_url('https://evil.test/photo/abc')
    assert not image_url('https://googleusercontent.com.evil.test/a')
    assert not image_url('http://lh3.googleusercontent.com/a')
    assert image_url('https://lh3.googleusercontent.com/a')


def test_trip_does_not_mix_days_and_no_padding(tmp_path):
    s=Store(tmp_path);jid=s.new_job(Request(style='trip',previews=9,details=9))
    e=Engine(s,Adapter(9));e.run(jid)
    for post in json.loads(s.job(jid)['posts']):
        assert len({s.candidate(cid)['taken'] for cid in post['ids']})==1
        assert len(post['ids'])==1  # 3 per event: do not pad to a 4-photo carousel.


def test_budget_validation():
    with pytest.raises(ValueError):Request(previews=501)
    with pytest.raises(ValueError):Request(details=51)
