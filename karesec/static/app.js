"use strict";
const TOKEN = document.querySelector('meta[name="token"]').content;
const $ = (s) => document.querySelector(s);
const STYLE_CYCLE = ["auto", "dump", "trip", "single"];
const CONNECTION_TEXT = {
  disconnected: "Bağlı değil",
  connected: "Bağlı",
  login_required: "Giriş gerekiyor",
  captcha: "Doğrulama gerekiyor",
  forbidden: "Erişim reddedildi",
  rate_limited: "Google yavaşlamamızı istedi",
  ui_changed: "Sayfa yapısı tanınmadı",
  person_required: "“Ben” kaynağı yok",
  browser: "Tarayıcı sorunu",
  network: "Ağ bağlantısı yok",
  error: "Hata",
};
let status = null;
let current = null; // görüntülenen iş
let busy = false;

async function api(path, options = {}) {
  const res = await fetch(path, {
    method: options.method || "GET",
    headers: { "Content-Type": "application/json", "X-Karesec-Token": TOKEN },
    body: options.body ? JSON.stringify(options.body) : undefined,
  });
  if (!res.ok) {
    let msg = "İşlem yapılamadı.";
    try { msg = (await res.json()).detail || msg; } catch (_) { /* boş */ }
    throw new Error(typeof msg === "string" ? msg : "İşlem yapılamadı.");
  }
  return res.headers.get("content-type")?.includes("json") ? res.json() : res;
}
const post = (path, body = {}) => api(path, { method: "POST", body });

function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === "class") node.className = v;
    else if (k.startsWith("on")) node.addEventListener(k.slice(2), v);
    else if (v === true) node.setAttribute(k, "");
    else if (v !== false && v != null) node.setAttribute(k, v);
  }
  for (const c of children.flat()) if (c != null) node.append(c.nodeType ? c : document.createTextNode(c));
  return node;
}
function showError(e) { $("#error").textContent = e ? (e.message || String(e)) : ""; }
async function act(fn) {
  if (busy) return;
  busy = true; showError(null);
  try { await fn(); } catch (e) { showError(e); } finally { busy = false; await refresh(); }
}
const mb = (b) => (b / 1048576).toFixed(1) + " MB";
const isActive = (j) => j && ["queued", "running", "cancelling"].includes(j.status);

function stepOf(job) {
  const p = job.phase || "";
  if (job.status === "done") return 4;
  if (p.startsWith("Gönderi")) return 3;
  if (p.startsWith("Benzer") || p.startsWith("Seçilen")) return 2;
  return 1;
}

function renderStatus() {
  const s = status;
  const c = s.connection;
  const pill = $("#connection");
  pill.textContent = CONNECTION_TEXT[c.state] || c.state;
  pill.className = "pill " + (c.state === "connected" ? "ok" : c.state === "disconnected" ? "" : "warn");
  $("#connection-text").textContent = c.message || "";
  $("#demo").hidden = !s.adapter.demo;
  $("#connect").textContent = s.adapter.demo ? "Deneme klasörünü bağla" : (c.state === "connected" ? "Tarayıcıyı yeniden aç" : "Google hesabını bağla");
  $("#person").textContent = s.person_set
    ? "Kayıtlı. “Benim olduğum kareler” bu sayfadan aranır."
    : "Kayıtlı değil. KareSeç tarayıcısında Google Fotoğraflar'da kendi yüzünüzün kişi sayfasını açıp bu düğmeye basın. Kimliğiniz tahmin edilmez.";
  const items = Object.values(s.models.items);
  const installed = items.filter((m) => m.installed).length;
  const m = s.models.state;
  $("#models").textContent = (m.message ? m.message + " " : "") + (installed === items.length
    ? "Kurulu: sahne benzerliği ve yüz varlığı yerel modellerle ölçülüyor."
    : "Kurulu değil: benzerlik ve kalite ölçümleri kural tabanlı (OpenCV) çalışıyor; model sonucu gibi gösterilmez.");
  $("#models-install").disabled = installed === items.length || m.state === "running";
  $("#cache").textContent = `${s.cache.files} dosya, ${mb(s.cache.bytes)} / ${mb(s.cache.limit)} sınır.`;
  $("#probe").textContent = s.probe ? `Son tanı kaydedildi: ${s.probe.file} (~/.karesec klasöründe).` : "";

  const jobs = s.jobs;
  if (!current || !jobs.find((j) => j.id === current)) current = jobs[0]?.id ?? null;
  const job = jobs.find((j) => j.id === current);
  renderProgress(job);
  renderResults(job);
}

function renderProgress(job) {
  const box = $("#progress");
  if (!job) { box.hidden = true; return; }
  box.hidden = false;
  const step = stepOf(job);
  for (const li of box.querySelectorAll(".steps li")) {
    const n = Number(li.dataset.step);
    li.className = n < step ? "done" : n === step && isActive(job) ? "active" : step > 3 ? "done" : "";
  }
  $("#phase").textContent = job.phase || "";
  const r = job.request;
  const parts = [`${job.previews}/${r.previews} aday incelendi`, `${job.details}/${r.details} kare ayrıntılı`, `${mb(job.bytes)} indirildi`];
  if (job.reused) parts.push(`${job.reused} kare önceki turdan`);
  if (job.failed) parts.push(`${job.failed} indirme başarısız (sayılmadı)`);
  if (job.first_result_seconds != null) parts.push(`ilk öneri ${job.first_result_seconds} sn`);
  $("#counts").textContent = parts.join(" · ");
  $("#cancel").hidden = !isActive(job);
  $("#resume").hidden = !["paused", "error", "blocked", "cancelled"].includes(job.status);
}

function renderResults(job) {
  const root = $("#results");
  root.replaceChildren();
  $("#steer").hidden = !job || isActive(job);
  if (!job) return;
  const editable = !isActive(job);
  if (!job.posts.length) {
    if (job.status === "done") root.append(el("p", { class: "muted" }, "Bu turda paylaşılabilir bir set oluşmadı."));
    return;
  }
  if (isActive(job)) root.append(el("p", { class: "muted" }, "Ara sonuçlar; arama sürdükçe güncellenebilir. Düzenlemek için bitmesini bekleyin veya durdurun."));
  job.posts.forEach((p, index) => root.append(renderPost(job, p, index, editable)));
}

function renderPost(job, p, index, editable) {
  const pinned = new Set(status.pinned || []);
  const v = Date.now();
  const base = `/api/jobs/${job.id}/posts/${index}`;
  const kindText = p.ids.length > 1 ? `${p.ids.length} fotoğraflık karusel` : "Tek fotoğraf";
  const crop = p.crop || "4:5";
  const coverSrc = crop === "original" ? `/api/image/${p.ids[0]}?size=1200` : `${base}/crop/0?v=${v}`;
  const thumbs = p.ids.map((cid, pos) => {
    const src = crop === "original" ? `/api/image/${cid}?size=400` : `${base}/crop/${pos}?v=${v}`;
    const isPinned = (p.pinned_ids || []).includes(cid) || pinned.has(cid);
    return el("div", { class: "thumb" + (crop === "original" ? " original" : "") + (isPinned ? " pinned" : "") },
      el("img", { src, alt: `${pos + 1}. fotoğraf`, loading: "lazy" }),
      el("span", { class: "badge" }, pos === 0 ? "Kapak" : `${pos + 1}.`),
      editable ? el("div", { class: "tools" },
        el("button", { title: "Sola al", disabled: pos === 0, onclick: () => move(job, index, pos, -1) }, "←"),
        el("button", { title: "Sağa al", disabled: pos === p.ids.length - 1, onclick: () => move(job, index, pos, 1) }, "→"),
        el("button", { class: isPinned ? "on" : "", onclick: () => act(() => post(`/api/feedback/${cid}`, { pinned: !isPinned })) }, isPinned ? "Sabit" : "Bu fotoğraf kalsın"),
        el("button", { disabled: isPinned, onclick: () => act(() => post(`${base}/replace`, { position: pos })) }, "Bu fotoğrafı değiştir"),
      ) : null);
  });
  const cropButtons = ["4:5", "1:1", "original"].map((c) => el("button", {
    class: c === crop ? "on" : "", disabled: !editable,
    onclick: () => act(() => post(base, { crop: c })),
  }, c === "original" ? "Orijinal" : c));
  return el("article", { class: "post" },
    el("div", { class: "post-head" },
      el("h2", {}, `Öneri ${index + 1} · ${kindText}`),
      el("span", { class: "muted small" }, p.event_label || "")),
    el("img", { class: "cover", src: coverSrc, alt: "Kapak önerisi" }),
    el("ul", { class: "reasons" }, (p.reasons || []).map((r) => el("li", {}, r))),
    el("div", { class: "strip" }, thumbs),
    el("div", { class: "actions" },
      el("span", { class: "muted small" }, "Kırpma:"), ...cropButtons,
      el("button", { class: p.accepted ? "on" : "", disabled: !editable || p.accepted, onclick: () => act(() => post(`${base}/accept`)) }, p.accepted ? "Beğenildi" : "Bunu sevdim"),
      editable ? el("a", { href: `${base}/export?size=full`, download: "" }, "Dışa aktar (tam boyut)") : null,
      editable ? el("a", { href: `${base}/export?size=1080`, download: "" }, "Dışa aktar (1080 px)") : null,
    ));
}

function move(job, index, pos, delta) {
  const ids = [...job.posts[index].ids];
  [ids[pos], ids[pos + delta]] = [ids[pos + delta], ids[pos]];
  act(() => post(`/api/jobs/${job.id}/posts/${index}`, { ids }));
}

function formRequest() {
  const f = new FormData($("#search"));
  const body = {};
  for (const [k, v] of f.entries()) if (v) body[k] = v;
  return body;
}

async function startJob(body) {
  const res = await post("/api/jobs", body);
  current = res.id;
}

function steer(kind) {
  const job = status.jobs.find((j) => j.id === current);
  if (!job) return;
  const r = { ...job.request };
  delete r.seed;
  const body = { style: r.style, query: r.query || undefined, start: r.start || undefined, end: r.end || undefined, continue_from: job.id };
  if (kind === "older") body.older = true;
  if (kind === "me") {
    if (!status.person_set) { showError(new Error("Önce Ayarlar'dan “Ben” kaynağını kaydedin.")); return; }
    body.style = "me";
  }
  if (kind === "style") body.style = STYLE_CYCLE[(STYLE_CYCLE.indexOf(r.style) + 1) % STYLE_CYCLE.length];
  act(() => startJob(body));
}

async function refresh() {
  try {
    status = await api("/api/status");
    renderStatus();
  } catch (e) { showError(e); }
}

document.addEventListener("DOMContentLoaded", () => {
  $("#connect").addEventListener("click", () => act(() => post("/api/connect")));
  $("#search").addEventListener("submit", (e) => { e.preventDefault(); act(() => startJob(formRequest())); });
  $("#cancel").addEventListener("click", () => current && act(() => post(`/api/jobs/${current}/cancel`)));
  $("#resume").addEventListener("click", () => current && act(() => post(`/api/jobs/${current}/resume`)));
  for (const b of document.querySelectorAll("[data-steer]")) b.addEventListener("click", () => steer(b.dataset.steer));
  $("#person-set").addEventListener("click", () => act(() => post("/api/person/from-current-page")));
  $("#person-clear").addEventListener("click", () => act(() => post("/api/person/clear")));
  $("#models-install").addEventListener("click", () => act(() => post("/api/models/install")));
  $("#probe-run").addEventListener("click", () => act(() => post("/api/probe")));
  $("#cache-clear").addEventListener("click", () => confirm("Önbellekteki görüntüler silinsin mi? Kaynak fotoğraflarınız etkilenmez.") && act(() => post("/api/cache/clear")));
  $("#reset").addEventListener("click", () => confirm("Beğeniler, sabitler ve “Ben” kaynağı sıfırlansın mı?") && act(() => post("/api/preferences/reset")));
  refresh();
  setInterval(() => { if (!busy) refresh(); }, 1500);
});
