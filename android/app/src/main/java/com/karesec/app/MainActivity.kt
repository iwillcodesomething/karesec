package com.karesec.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.karesec.engine.Item
import com.karesec.engine.Post
import com.karesec.engine.Search
import com.karesec.engine.Style
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: KareViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                App(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Google Fotoğraflar'da seçilip "Paylaş > KareSeç" ile gönderilen kareler. */
    private fun handleShare(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_SEND_MULTIPLE ->
                (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) vm.importCloud(uris, "share")
    }
}

private fun permissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: KareViewModel) {
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var settings by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshAccess() }
    val limit = remember { vm.pickLimit().coerceAtLeast(2) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(limit)) { uris ->
        vm.importCloud(uris, "picker")
    }

    // İzin, ayarlardan dönünce değişmiş olabilir (Android 14 kısmi erişim).
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refreshAccess() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it); vm.message = null }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("KareSeç") }, actions = { TextButton(onClick = { settings = true }) { Text("Ayarlar") } })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        val snap = vm.snap
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { AccessCard(vm.access, onAsk = { launcher.launch(permissions()) }, onSettings = { openAppSettings(ctx) }) }
            item { DriverCard(vm) }
            item {
                CloudCard(vm, limit, onPick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
            }
            item { SearchCard(vm, enabled = vm.ready && (vm.access != Access.NONE || vm.cloudCount > 0) && !snap.running && vm.importing == null) }
            if (snap.status != "new") item { ProgressCard(vm) }
            itemsIndexed(snap.posts, key = { _, p -> p.id }) { i, p -> PostCard(vm, i, p, snap.items, editable = !snap.running) }
            if (snap.posts.isNotEmpty() || snap.status in setOf("done", "cancelled")) item { SteerCard(vm, enabled = !snap.running) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    if (settings) SettingsDialog(vm) { settings = false }
    vm.probeReport?.let { r -> ProbeDialog(r) { vm.probeReport = null } }
}

@Composable
private fun DriverCard(vm: KareViewModel) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Google Fotoğraflar'ı otomatik tara (deneme)", fontWeight = FontWeight.SemiBold)
            Text(
                "KareSeç, Google Fotoğraflar uygulamasını senin yerine açar ve farklı dönemlere kaydırır; ekranda zaten görünen küçük " +
                    "resimleri okur, yalnız en güçlü adayları tam ekran açar. Tek tek seçmen gerekmez. " +
                    "Sil, arşivle, düzenle, paylaş gibi düğmelere dokunmaz; beklenmeyen bir ekranda durur.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (Build.VERSION.SDK_INT < 30) {
                Text("Bu özellik Android 11 ve üstünde çalışır.", color = MaterialTheme.colorScheme.error)
                return@Column
            }
            if (!vm.driverOn) {
                Text("İzni açmak için iki adım:", fontWeight = FontWeight.SemiBold)
                Text(
                    "1. Uygulama bilgisi > sağ üstteki ⋮ > \"Kısıtlı ayarlara izin ver\" (Android 13 ve üstünde, uygulama mağaza dışından kurulduysa gerekir; menüde yoksa geç).\n" +
                        "2. Erişilebilirlik > Yüklü uygulamalar > KareSeç > Aç.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { openAppSettings(ctx) }) { Text("Uygulama bilgisi") }
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Erişilebilirlik") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Yalnız Wi-Fi'de tara", Modifier.weight(1f))
                    Switch(checked = vm.wifiOnly, onCheckedChange = vm::changeWifiOnly)
                }
                Text("Taranmış kare: ${vm.screenCount}", style = MaterialTheme.typography.labelLarge)
                vm.scanText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (vm.scanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val busy = vm.scanning || vm.snap.running || vm.importing != null
                    Button(onClick = vm::scanAndFind, enabled = !busy && vm.ready) { Text("Tara ve gönderi bul") }
                    if (busy) OutlinedButton(onClick = vm::stop) { Text("Durdur") }
                    else OutlinedButton(onClick = vm::probe) { Text("Ekranı tanı") }
                }
                vm.dataLine?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    "Tahmini veri: önizleme 6–15 MB, tam ekran adaylar 8–16 MB. Ölçüm telefonun toplam indirmesidir; başka uygulamalar da sayılır.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProbeDialog(report: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tanı raporu") },
        text = {
            Column(Modifier.height(360.dp)) {
                Text("Kişi, yer ve albüm adları ▢ ile gizlendi. Raporu bana iletebilirsin.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                LazyColumn { item { Text(report, style = MaterialTheme.typography.bodySmall) } }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report), "Tanı raporunu paylaş"))
            }) { Text("Paylaş") }
        },
        dismissButton = {
            TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("KareSeç tanı", report))
                onClose()
            }) { Text("Kopyala ve kapat") }
        },
    )
}

private fun openAppSettings(ctx: Context) {
    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
}

@Composable
private fun AccessCard(access: Access, onAsk: () -> Unit, onSettings: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (access) {
                Access.FULL -> Text("Telefondaki fotoğraflara erişim açık.", fontWeight = FontWeight.SemiBold)
                Access.PARTIAL -> {
                    Text("Yalnız seçtiğin fotoğraflara erişim var.", fontWeight = FontWeight.SemiBold)
                    Text("KareSeç senden fotoğraf seçmeni beklemez; iyi sonuç için tam erişim gerekir. Şu an arama yalnız seçtiğin kareler arasında yapılır.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSettings) { Text("Tüm fotoğraflara izin ver") }
                    }
                }
                Access.NONE -> {
                    Text("Başlamak için fotoğraflarını okuma izni gerekiyor.", fontWeight = FontWeight.SemiBold)
                    Text("İzin istendiğinde \"Tümüne izin ver\" seçeneğini seç. Fotoğraflar telefondan çıkmaz; uygulamanın internet izni yoktur.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onAsk) { Text("İzin ver") }
                        OutlinedButton(onClick = onSettings) { Text("Ayarları aç") }
                    }
                }
            }
            Text(
                "Galeri izni telefondaki fotoğrafları kapsar. Yalnız bulutta duran kareler için aşağıdaki Google Fotoğraflar kartını kullan.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CloudCard(vm: KareViewModel, limit: Int, onPick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Google Fotoğraflar (bulut)", fontWeight = FontWeight.SemiBold)
            Text(
                "Google, 2025'ten beri uygulamaların bulut arşivini kendi başına okumasına izin vermiyor. " +
                    "Bulut karelerini KareSeç'e bir kez büyük bir parça hâlinde ver; hangilerinin gönderi olacağını KareSeç seçer.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "İpucu: açılan seçicide Albümler sekmesinden bir albüm ya da bir dönem aç ve çok sayıda kare işaretle (tek seferde en çok $limit). " +
                    "Daha fazlası için tekrar ekle. Google Fotoğraflar uygulamasında kareleri seçip Paylaş > KareSeç de olur.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val imp = vm.importing
            if (imp != null) {
                Text("Kareler alınıyor: ${imp.first}/${imp.second} (bulutta duranları Google Fotoğraflar indiriyor)")
                LinearProgressIndicator(progress = { if (imp.second == 0) 0f else imp.first.toFloat() / imp.second }, modifier = Modifier.fillMaxWidth())
            } else {
                Text("Bulut havuzu: ${vm.cloudCount} kare", style = MaterialTheme.typography.labelLarge)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPick, enabled = imp == null && !vm.snap.running) { Text("Google Fotoğraflar'dan ekle") }
                if (vm.cloudCount > 0) OutlinedButton(onClick = vm::clearCloud, enabled = imp == null && !vm.snap.running) { Text("Havuzu boşalt") }
            }
            Text(
                "Seçicide bulut kareleri görünmüyorsa: seçicinin sağ üstündeki menüden ayarları açıp bulut medya uygulaması olarak Google Fotoğraflar'ı seç.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchCard(vm: KareViewModel, enabled: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tarz", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Style.AUTO to "Otomatik", Style.DUMP to Style.DUMP.label, Style.TRIP to Style.TRIP.label,
                    Style.SINGLE to Style.SINGLE.label, Style.ME to Style.ME.label).forEach { (s, label) ->
                    FilterChip(selected = vm.style == s, onClick = { vm.style = s }, label = { Text(label) })
                }
            }
            Text("Tarih", fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                vm.rangeOptions().forEach { (label, a, b) ->
                    FilterChip(selected = vm.rangeLabel == label, onClick = { vm.setRange(label, a, b) }, label = { Text(label) })
                }
            }
            if (vm.cloudCount > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !vm.cloudOnly, onClick = { vm.cloudOnly = false }, label = { Text("Galeri + bulut") })
                    FilterChip(selected = vm.cloudOnly, onClick = { vm.cloudOnly = true }, label = { Text("Yalnız Google Fotoğraflar seçimi") })
                }
            }
            Button(onClick = { vm.find() }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Bana gönderi bul", style = MaterialTheme.typography.titleMedium)
            }
            if (!vm.ready) Text("Yerel modeller hazırlanıyor…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ProgressCard(vm: KareViewModel) {
    val s = vm.snap
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (s.running) {
                val steps = listOf(Search.PHASE_DISCOVER, Search.PHASE_DETAIL, Search.PHASE_COMPOSE)
                steps.forEachIndexed { i, st ->
                    val active = s.phase == st
                    Text("${i + 1}. $st", fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val frac = if (s.budgetPreviews == 0) 0f else (s.previews.toFloat() / s.budgetPreviews).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            } else {
                Text(s.phase, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "İncelenen: ${s.previews}/${s.budgetPreviews} önizleme, ${s.details}/${s.budgetDetails} ayrıntı" +
                    (if (s.reused > 0) " · önbellekten ${s.reused}" else "") +
                    (if (s.libraryCount > 0) " · erişilebilen ${s.libraryCount} fotoğraf" else ""),
                style = MaterialTheme.typography.bodySmall,
            )
            if (s.running) OutlinedButton(onClick = { vm.stop() }) { Text("Durdur") }
        }
    }
}

@Composable
private fun Thumb(vm: KareViewModel, item: Item?, id: Long, crop: String, px: Int, modifier: Modifier) {
    val bmp by produceState<Bitmap?>(null, id, crop, px) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val t = vm.library.thumbnail(id, px)
                val r = vm.exporter.cropRect(t.width, t.height, item, crop)
                Bitmap.createBitmap(t, r[0], r[1], r[2], r[3])
            }.getOrNull()
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun ratioOf(crop: String) = when (crop) { "4:5" -> 0.8f; "1:1" -> 1f; else -> 0.8f }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostCard(vm: KareViewModel, index: Int, post: Post, items: Map<Long, Item>, editable: Boolean) {
    var sel by remember(post.id) { mutableStateOf(0) }
    val ctx = LocalContext.current
    if (sel >= post.ids.size) sel = 0
    val selId = post.ids[sel]
    val selItem = items[selId]
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = when (post.kind) { "single" -> "Tek fotoğraf"; else -> "Kaydırmalı gönderi · ${post.ids.size} kare" }
            Text("Öneri ${index + 1}: $title", fontWeight = FontWeight.Bold)
            Text(post.eventLabel, style = MaterialTheme.typography.bodySmall)
            Thumb(vm, selItem, selId, post.crop, 720,
                Modifier.fillMaxWidth().aspectRatio(ratioOf(post.crop)).clip(RoundedCornerShape(10.dp)))
            if (post.ids.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    post.ids.forEachIndexed { i, id ->
                        val m = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)).clickable { sel = i }
                            .let { if (i == sel) it.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else it }
                        Box {
                            Thumb(vm, items[id], id, "1:1", 160, m)
                            if (i == 0) Text("Kapak", Modifier.background(Color(0xAA000000)).padding(horizontal = 4.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                            if (items[id]?.pinned == true) Text("Kalsın", Modifier.align(Alignment.BottomStart).background(Color(0xAA000000))
                                .padding(horizontal = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Text("Seçili kare (${sel + 1}/${post.ids.size}):", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (post.ids.size > 1) {
                    OutlinedButton(enabled = editable && sel > 0, onClick = { vm.move(index, sel, -1); sel -= 1 }) { Text("←") }
                    OutlinedButton(enabled = editable && sel < post.ids.size - 1, onClick = { vm.move(index, sel, 1); sel += 1 }) { Text("→") }
                }
                OutlinedButton(enabled = editable, onClick = { vm.pin(selId) }) {
                    Text(if (selItem?.pinned == true) "Sabitlemeyi kaldır" else "Bu fotoğraf kalsın")
                }
                OutlinedButton(enabled = editable, onClick = { vm.replace(index, sel) }) { Text("Bu fotoğrafı değiştir") }
                OutlinedButton(enabled = editable, onClick = { vm.markMe(selId) }) { Text("Bu benim") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("4:5", "1:1").forEach { c ->
                    FilterChip(selected = post.crop == c, enabled = editable, onClick = { vm.setCrop(index, c) }, label = { Text(c) })
                }
            }
            post.reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = editable && !post.liked, onClick = { vm.like(index) }) { Text(if (post.liked) "Sevildi" else "Bunu sevdim") }
                Button(enabled = editable, onClick = { vm.share(index) { ctx.startActivity(it) } }) { Text("Paylaş") }
                OutlinedButton(enabled = editable, onClick = { vm.save(index) }) { Text("Galeriye kaydet") }
            }
            Text("Paylaş, telefonun paylaşım menüsünü açar; Instagram'ı sen seçersin. Otomatik paylaşım yapılmaz.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SteerCard(vm: KareViewModel, enabled: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Yönlendir", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = enabled, onClick = { vm.steer("older") }) { Text("Daha eski tarihlerden bul") }
                OutlinedButton(enabled = enabled, onClick = { vm.steer("me") }) { Text("Daha çok benim olduğum kareler") }
                OutlinedButton(enabled = enabled, onClick = { vm.steer("style") }) { Text("Başka tarz dene") }
                Button(enabled = enabled, onClick = { vm.steer("more") }) { Text("Aramaya devam et") }
            }
        }
    }
}

@Composable
private fun SettingsDialog(vm: KareViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Kapat") } },
        title = { Text("Ayarlar ve gizlilik") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("Yerel modeller", fontWeight = FontWeight.SemiBold); Text(vm.modelInfo, style = MaterialTheme.typography.bodySmall) }
                item {
                    Text("Bu benim", fontWeight = FontWeight.SemiBold)
                    Text("Kayıtlı yüz: ${vm.prefs.meRefs.size}/5. Yalnız senin işaretlediğin yüzler saklanır; başkalarınınki saklanmaz.",
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = vm::clearMe) { Text("\"Bu benim\" bilgilerini sil") }
                }
                item {
                    Text("Yerel ölçümler", fontWeight = FontWeight.SemiBold)
                    Text(vm.metrics.summary(), style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = {
                            val cm = ctx.getSystemService(ClipboardManager::class.java)
                            cm.setPrimaryClip(ClipData.newPlainText("KareSeç ölçümler", vm.metrics.summary()))
                        }) { Text("Kopyala") }
                        TextButton(onClick = vm::resetMetrics) { Text("Sıfırla") }
                    }
                }
                item {
                    Text("Veriler", fontWeight = FontWeight.SemiBold)
                    Text("Analiz önbelleği: ${vm.cacheCount} kare", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = vm::clearCache) { Text("Önbelleği temizle") }
                    TextButton(onClick = vm::resetPrefs) { Text("Beğenileri sıfırla") }
                    TextButton(onClick = vm::clearSession) { Text("Önerileri temizle") }
                }
                item {
                    Text("Gizlilik", fontWeight = FontWeight.SemiBold)
                    Text(
                        "KareSeç'in internet izni yoktur; fotoğraflar, yüz bilgileri ve ölçümler bu telefondan çıkmaz. " +
                            "Asıl fotoğraflar silinmez, değiştirilmez, taşınmaz. Paylaş ve Galeriye kaydet yeni kopyalar üretir. " +
                            "Google Fotoğraflar'dan eklenen karelerin küçültülmüş kopyaları yalnız uygulamanın kendi alanında durur; \"Havuzu boşalt\" ile silinir. " +
                            "Bulutta duran kareyi indiren, KareSeç değil Android seçicisi ya da Google Fotoğraflar'dır. " +
                            "İnsanların görünüşü puanlanmaz.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
    )
}
