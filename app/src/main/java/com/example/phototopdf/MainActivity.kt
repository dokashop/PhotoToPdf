package com.example.phototopdf

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import com.yalantis.ucrop.UCrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class Item(val id: Long, val uri: Uri, val rot: Int = 0)

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) incoming = sharedUris(intent)
        setContent { MaterialTheme { App(incoming) { incoming = emptyList() } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming = sharedUris(intent)
    }
}

@Suppress("DEPRECATION")
fun sharedUris(i: Intent?): List<Uri> {
    if (i == null) return emptyList()
    val t33 = Build.VERSION.SDK_INT >= 33
    return when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (t33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        )
        Intent.ACTION_SEND_MULTIPLE ->
            (if (t33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)) ?: emptyList<Uri>()
        else -> emptyList()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(incoming: List<Uri>, onConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<Item>() }
    val idGen = remember { AtomicLong() }
    var cropId by remember { mutableStateOf(-1L) }
    var busy by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        uris.forEach { items.add(Item(idGen.incrementAndGet(), it)) }
    }
    val cropper = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val out = r.data?.let { UCrop.getOutput(it) }
            val i = items.indexOfFirst { it.id == cropId }
            if (out != null && i >= 0) items[i] = items[i].copy(uri = out)
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { out ->
        if (out != null) {
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { buildPdf(ctx, items.toList(), out) }.isSuccess }
                busy = false
                snack.showSnackbar(if (ok) "PDF збережено" else "Помилка збереження")
            }
        }
    }

    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            val copies = withContext(Dispatchers.IO) {
                incoming.mapNotNull { u ->
                    runCatching {
                        val f = File(ctx.cacheDir, "share_${System.nanoTime()}.jpg")
                        ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                        Uri.fromFile(f)
                    }.getOrNull()
                }
            }
            copies.forEach { items.add(Item(idGen.incrementAndGet(), it)) }
            onConsumed()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = { TopAppBar(title = { Text("Фото в PDF") }) },
        bottomBar = {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.weight(1f)
                ) { Text("Додати фото") }
                Button(
                    onClick = { saver.launch("photos.pdf") },
                    enabled = items.isNotEmpty() && !busy,
                    modifier = Modifier.weight(1f)
                ) { Text(if (busy) "Зачекайте…" else "Зберегти PDF") }
            }
        }
    ) { pad ->
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { Text("Додайте фото") }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(80.dp).clip(MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
                            AsyncImage(
                                model = item.uri, contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().rotate(item.rot.toFloat())
                            )
                        }
                        Text("${i + 1}", Modifier.width(24.dp).padding(start = 6.dp))
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { if (i > 0) items.add(i - 1, items.removeAt(i)) },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("↑") }
                        TextButton(onClick = { if (i < items.lastIndex) items.add(i + 1, items.removeAt(i)) },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("↓") }
                        TextButton(onClick = { items[i] = item.copy(rot = (item.rot + 90) % 360) },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("⟳") }
                        TextButton(onClick = {
                            cropId = item.id
                            val dest = Uri.fromFile(File(ctx.cacheDir, "crop_${System.nanoTime()}.jpg"))
                            cropper.launch(UCrop.of(item.uri, dest).getIntent(ctx))
                        }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("✂") }
                        TextButton(onClick = { items.removeAt(i) },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("✕") }
                    }
                }
            }
        }
    }
}

fun decode(ctx: Context, uri: Uri, max: Int): Bitmap? {
    val cr = ctx.contentResolver
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / s > max * 2) s *= 2
    val bmp = cr.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
    } ?: return null
    val ori = cr.openInputStream(uri)?.use {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } ?: ExifInterface.ORIENTATION_NORMAL
    val deg = when (ori) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
    return if (deg == 0f) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
}

fun buildPdf(ctx: Context, items: List<Item>, out: Uri) {
    val doc = PdfDocument()
    try {
        var n = 0
        for (it in items) {
            var bmp = decode(ctx, it.uri, 1600) ?: continue
            if (it.rot % 360 != 0) {
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(it.rot.toFloat()) }, true)
            }
            val w = 595
            val h = (w * bmp.height.toFloat() / bmp.width).toInt().coerceAtLeast(1)
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++n).create())
            page.canvas.drawBitmap(bmp, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            doc.finishPage(page)
            bmp.recycle()
        }
        ctx.contentResolver.openOutputStream(out)!!.use { doc.writeTo(it) }
    } finally {
        doc.close()
    }
}
