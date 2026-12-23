package com.alssaedy.teledrive.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alssaedy.teledrive.data.MediaKind
import com.alssaedy.teledrive.data.detectMediaKind
import com.alssaedy.teledrive.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

fun mediaKindIcon(kind: MediaKind): ImageVector = when (kind) {
    MediaKind.VIDEO -> Icons.Rounded.VideoFile
    MediaKind.AUDIO -> Icons.Rounded.AudioFile
    MediaKind.IMAGE -> Icons.Rounded.Image
    MediaKind.PDF -> Icons.Rounded.PictureAsPdf
    MediaKind.DOCUMENT -> Icons.Rounded.Description
    MediaKind.ARCHIVE -> Icons.Rounded.FolderZip
    MediaKind.FOLDER -> Icons.Rounded.Folder
    MediaKind.OTHER -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

fun mediaKindColor(kind: MediaKind): Color = when (kind) {
    MediaKind.VIDEO -> BrandBlue
    MediaKind.AUDIO -> BrandTeal
    MediaKind.IMAGE -> StatusGreen
    MediaKind.PDF -> StatusRed
    MediaKind.DOCUMENT -> StatusAmber
    MediaKind.ARCHIVE -> TextSecondary
    MediaKind.FOLDER -> BrandBlue
    MediaKind.OTHER -> TextMuted
}

@Composable
fun MediaTypeBadge(
    fileName: String,
    mimeType: String = "",
    modifier: Modifier = Modifier
) {
    val kind = remember(fileName, mimeType) { detectMediaKind(fileName, mimeType) }
    val tint = mediaKindColor(kind)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(7.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(0.8.dp, tint.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                mediaKindIcon(kind),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp)
            )
            Text(
                kind.labelAr,
                color = tint,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

fun openInExternalPlayer(
    context: Context,
    uriStr: String,
    mimeType: String,
    fallbackMimeFromName: String = ""
) {
    val effectiveMime = mimeType.ifBlank {
        when (detectMediaKind(fallbackMimeFromName, mimeType)) {
            MediaKind.VIDEO -> "video/*"
            MediaKind.AUDIO -> "audio/*"
            MediaKind.IMAGE -> "image/*"
            MediaKind.PDF -> "application/pdf"
            else -> "*/*"
        }
    }
    runCatching {
        val uri = Uri.parse(uriStr)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (uriStr.startsWith("http://") || uriStr.startsWith("https://")) {
                setData(uri)
            } else {
                setDataAndType(uri, effectiveMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "فتح باستخدام"))
    }.onFailure {
        Toast.makeText(context, "لا يوجد مشغّل متاح لفتح هذا الملف.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun InAppMediaPlayerDialog(
    title: String,
    mediaUri: String,
    mimeType: String,
    authHeaders: Map<String, String> = emptyMap(),
    externalOpenUri: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val kind = remember(title, mimeType) { detectMediaKind(title, mimeType) }
    val extTarget = externalOpenUri?.takeIf { it.isNotBlank() } ?: mediaUri

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .wrapContentHeight(),
            shape = RoundedCornerShape(18.dp),
            color = CardDark,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MediaTypeBadge(fileName = title, mimeType = mimeType)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted)
                    }
                }

                Spacer(Modifier.height(10.dp))

                when (kind) {
                    MediaKind.VIDEO -> {
                        var isBuffering by remember { mutableStateOf(true) }
                        var loadError by remember { mutableStateOf<String?>(null) }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        val ctrl = MediaController(ctx)
                                        ctrl.setAnchorView(this)
                                        setMediaController(ctrl)
                                        setOnPreparedListener { mp ->
                                            isBuffering = false
                                            mp.isLooping = false
                                            start()
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            isBuffering = false
                                            loadError = "تعذّر تشغيل الفيديو داخلياً، جرّب المشغّل الخارجي."
                                            true
                                        }
                                        if (authHeaders.isNotEmpty()) {
                                            setVideoURI(Uri.parse(mediaUri), authHeaders)
                                        } else {
                                            setVideoURI(Uri.parse(mediaUri))
                                        }
                                    }
                                }
                            )
                            if (isBuffering && loadError == null) {
                                CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                            }
                            loadError?.let { err ->
                                Text(err, color = StatusRed, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                            }
                        }
                    }

                    MediaKind.AUDIO -> {
                        InAppAudioPlayerBox(
                            mediaUri = mediaUri,
                            authHeaders = authHeaders
                        )
                    }

                    MediaKind.IMAGE -> {
                        InAppImageViewerBox(
                            mediaUri = mediaUri,
                            authHeaders = authHeaders
                        )
                    }

                    else -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CardElevated)
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    mediaKindIcon(kind),
                                    contentDescription = null,
                                    tint = mediaKindColor(kind),
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "هذا الملف من نوع ${kind.labelAr}. افتحه في التطبيق المناسب على هاتفك.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            openInExternalPlayer(context, extTarget, mimeType, title)
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = AccentPillBg.copy(alpha = 0.55f),
                            contentColor = BrandBlue
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("مشغّل خارجي", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text("إغلاق", color = TextSecondary, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InAppAudioPlayerBox(
    mediaUri: String,
    authHeaders: Map<String, String>
) {
    val context = LocalContext.current
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val player = remember(mediaUri) { MediaPlayer() }

    DisposableEffect(mediaUri) {
        runCatching {
            if (authHeaders.isNotEmpty()) {
                player.setDataSource(context, Uri.parse(mediaUri), authHeaders)
            } else {
                player.setDataSource(context, Uri.parse(mediaUri))
            }
            player.setOnPreparedListener { mp ->
                isPrepared = true
                durationMs = mp.duration.coerceAtLeast(1)
                mp.start()
                isPlaying = true
            }
            player.setOnCompletionListener {
                isPlaying = false
                positionMs = durationMs
            }
            player.setOnErrorListener { _, _, _ ->
                errorMsg = "تعذّر تشغيل الصوت داخلياً، جرّب المشغّل الخارجي."
                true
            }
            player.prepareAsync()
        }.onFailure {
            errorMsg = "تعذّر تحميل الصوت داخلياً."
        }
        onDispose {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
    }

    LaunchedEffect(isPlaying, isPrepared) {
        while (isPlaying && isPrepared) {
            positionMs = runCatching { player.currentPosition }.getOrDefault(positionMs)
            delay(350L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardElevated)
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (errorMsg != null) {
            Text(errorMsg!!, color = StatusRed, fontSize = 12.sp)
        } else if (!isPrepared) {
            CircularProgressIndicator(color = BrandTeal, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(6.dp))
            Text("جارٍ تجهيز الصوت...", fontSize = 12.sp, color = TextMuted)
        } else {
            IconButton(
                onClick = {
                    if (isPlaying) {
                        runCatching { player.pause() }
                        isPlaying = false
                    } else {
                        runCatching { player.start() }
                        isPlaying = true
                    }
                },
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(AccentPillBg)
            ) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = BrandBlue,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1f)),
                onValueChange = { newPos ->
                    positionMs = newPos.toInt()
                    runCatching { player.seekTo(positionMs) }
                },
                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                colors = SliderDefaults.colors(thumbColor = BrandBlue, activeTrackColor = BrandBlue)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatDurationMs(positionMs), fontSize = 11.sp, color = TextMuted)
                Text(formatDurationMs(durationMs), fontSize = 11.sp, color = TextMuted)
            }
        }
    }
}

@Composable
private fun InAppImageViewerBox(
    mediaUri: String,
    authHeaders: Map<String, String>
) {
    val context = LocalContext.current
    var bitmap by remember(mediaUri) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(mediaUri) { mutableStateOf(true) }

    LaunchedEffect(mediaUri) {
        loading = true
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                if (mediaUri.startsWith("http://") || mediaUri.startsWith("https://")) {
                    val conn = (URL(mediaUri).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 20000
                        authHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                    }
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } else {
                    context.contentResolver.openInputStream(Uri.parse(mediaUri))?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }
            }.getOrNull()
        }
        loading = false
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = 360.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
            bitmap != null -> Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            else -> Text("تعذّر عرض الصورة داخلياً، جرّب المشغّل الخارجي.", color = StatusRed, fontSize = 12.sp)
        }
    }
}

private fun formatDurationMs(ms: Int): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    val m = sec / 60
    val s = sec % 60
    return "%02d:%02d".format(m, s)
}
