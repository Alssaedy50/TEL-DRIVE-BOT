package com.alssaedy.teledrive.studio

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.alssaedy.teledrive.ui.ArabicText
import com.alssaedy.teledrive.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun DocumentStudioScreen(
    sharedImageUris: List<Uri>,
    onConsumeSharedImages: () -> Unit,
    onUploadFileToDrive: (Uri) -> Unit,
    onMessage: (String) -> Unit,
    onOpenPdfViewer: (Uri, String) -> Unit = { _, _ -> },
    externalEditPdfUri: Uri? = null,
    onConsumeExternalEditPdf: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0=Images->PDF/ZIP, 1=Merge PDF, 2=Edit/Split PDF, 3=Viewer
    var isProcessing by remember { mutableStateOf(false) }
    var progressLabel by remember { mutableStateOf("") }

    // Images -> PDF / ZIP state
    val imageItems = remember { mutableStateListOf<StudioImageItem>() }
    var pageSizeMode by rememberSaveable { mutableStateOf(StudioPageSizeMode.ORIGINAL) }
    var addPageNumbers by rememberSaveable { mutableStateOf(false) }
    var watermarkText by rememberSaveable { mutableStateOf("") }
    var outputBaseName by rememberSaveable {
        mutableStateOf("Iktifa_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}")
    }

    // Merge PDFs state
    val pdfMergeItems = remember { mutableStateListOf<StudioPdfItem>() }
    var mergePdfName by rememberSaveable {
        mutableStateOf("Merged_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}")
    }

    // Edit / Split PDF state
    var editPdfUri by remember { mutableStateOf<Uri?>(null) }
    var editPdfName by remember { mutableStateOf("") }
    val editPages = remember { mutableStateListOf<StudioPdfPageSpec>() }
    var rangeInput by rememberSaveable { mutableStateOf("") }

    // Open PDF in root full-screen viewer overlay
    LaunchedEffect(externalEditPdfUri) {
        val editTarget = externalEditPdfUri ?: return@LaunchedEffect
        subTab = 2
        val info = withContext(Dispatchers.IO) {
            DocumentStudioEngine.inspectPdfItem(context, editTarget, UUID.randomUUID().toString())
        }
        editPdfUri = editTarget
        editPdfName = info.name
        editPages.clear()
        for (i in 0 until info.pageCount) {
            editPages.add(StudioPdfPageSpec(sourcePageIndex = i, rotationDeg = 0, selected = true))
        }
        onConsumeExternalEditPdf()
    }

    // Last produced output dialog
    var lastOutputFile by remember { mutableStateOf<File?>(null) }

    // Consume shared images from Gallery (ACTION_SEND_MULTIPLE)
    LaunchedEffect(sharedImageUris) {
        if (sharedImageUris.isNotEmpty()) {
            subTab = 0
            val inspected = withContext(Dispatchers.IO) {
                sharedImageUris.map { uri ->
                    DocumentStudioEngine.inspectImageItem(context, uri, UUID.randomUUID().toString())
                }
            }
            imageItems.addAll(inspected)
            onConsumeSharedImages()
            onMessage("تم استيراد ${inspected.size} صورة إلى استوديو المستندات.")
        }
    }

    val scannerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val scannedUris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            if (scannedUris.isNotEmpty()) {
                scope.launch {
                    val inspected = withContext(Dispatchers.IO) {
                        scannedUris.map { uri ->
                            DocumentStudioEngine.inspectImageItem(context, uri, UUID.randomUUID().toString())
                        }
                    }
                    imageItems.addAll(inspected)
                    onMessage("تم مسح ${inspected.size} صفحة وإضافتها للاستوديو.")
                }
            }
        }
    }

    val launchDocumentScanner: () -> Unit = {
        val activity = context.findHostActivity()
        if (activity == null) {
            onMessage("تعذّر تشغيل الماسح الضوئي.")
        } else {
            runCatching {
                val options = GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setPageLimit(30)
                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                    .build()
                GmsDocumentScanning.getClient(options)
                    .getStartScanIntent(activity)
                    .addOnSuccessListener { intentSender ->
                        scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }
                    .addOnFailureListener { err ->
                        onMessage("الماسح الضوئي غير متاح: ${err.message ?: "تحقق من خدمات جوجل"}")
                    }
            }.onFailure { err ->
                onMessage("تعذّر فتح الماسح: ${err.message ?: "خطأ غير متوقع"}")
            }
        }
    }

    val pickImagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val inspected = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        DocumentStudioEngine.inspectImageItem(context, uri, UUID.randomUUID().toString())
                    }
                }
                imageItems.addAll(inspected)
            }
        }
    }

    val pickMergePdfsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val inspected = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        DocumentStudioEngine.inspectPdfItem(context, uri, UUID.randomUUID().toString())
                    }
                }
                pdfMergeItems.addAll(inspected)
            }
        }
    }

    val pickEditPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val info = withContext(Dispatchers.IO) {
                    DocumentStudioEngine.inspectPdfItem(context, uri, UUID.randomUUID().toString())
                }
                editPdfUri = uri
                editPdfName = info.name
                editPages.clear()
                for (i in 0 until info.pageCount) {
                    editPages.add(StudioPdfPageSpec(sourcePageIndex = i, rotationDeg = 0, selected = true))
                }
            }
        }
    }

    val pickViewerPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val (name, _, _) = DocumentStudioEngine.queryFileMeta(context, uri)
            onOpenPdfViewer(uri, name)
        }
    }

    fun getOutputFile(rawName: String, ext: String): File {
        val clean = rawName.trim().ifBlank { "Iktifa_${System.currentTimeMillis()}" }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .removeSuffix(".$ext")
        val docsDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "IktifaStudio")
        docsDir.mkdirs()
        return File(docsDir, "$clean.$ext")
    }

    fun fileToContentUri(file: File): Uri {
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun shareFile(file: File) {
        runCatching {
            val isPdf = file.name.endsWith(".pdf", ignoreCase = true)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = if (isPdf) "application/pdf" else "application/zip"
                putExtra(Intent.EXTRA_STREAM, fileToContentUri(file))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(share, "مشاركة ${file.name}"))
        }.onFailure { onMessage("تعذّر مشاركة الملف.") }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.AutoAwesomeMotion,
                contentDescription = null,
                tint = BrandBlue,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("استوديو المستندات", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 4-Mode Studio Segmented Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardDark)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val tabs = listOf(
                0 to "صور لـ PDF",
                1 to "دمج PDF",
                2 to "تحرير/تقسيم",
                3 to "المكتبة"
            )
            tabs.forEach { (idx, label) ->
                val sel = subTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (sel) BrandBlue else Color.Transparent)
                        .clickable { subTab = idx }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (sel) Color.White else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (isProcessing) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = BrandBlue, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(progressLabel.ifBlank { "جارٍ المعالجة..." }, color = Color.White, fontSize = 12.sp)
                }
            }
        }

        when (subTab) {
            // TAB 0: Lossless Images -> PDF / ZIP
            0 -> {
                var showImgOptions by remember { mutableStateOf(false) }
                if (showImgOptions) {
                    AlertDialog(
                        onDismissRequest = { showImgOptions = false },
                        containerColor = CardDark,
                        title = { Text("خيارات الملف", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = outputBaseName,
                                    onValueChange = { outputBaseName = it },
                                    label = { Text("اسم الملف", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilterChip(
                                        selected = pageSizeMode == StudioPageSizeMode.ORIGINAL,
                                        onClick = { pageSizeMode = StudioPageSizeMode.ORIGINAL },
                                        label = { Text("أصلي", fontSize = 11.sp) }
                                    )
                                    FilterChip(
                                        selected = pageSizeMode == StudioPageSizeMode.A4_FIT,
                                        onClick = { pageSizeMode = StudioPageSizeMode.A4_FIT },
                                        label = { Text("A4", fontSize = 11.sp) }
                                    )
                                    FilterChip(
                                        selected = addPageNumbers,
                                        onClick = { addPageNumbers = !addPageNumbers },
                                        label = { Text("ترقيم", fontSize = 11.sp) }
                                    )
                                }
                                OutlinedTextField(
                                    value = watermarkText,
                                    onValueChange = { watermarkText = it },
                                    label = { Text("علامة مائية", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showImgOptions = false }) {
                                Text("تم", color = BrandBlue, fontWeight = FontWeight.Bold)
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { pickImagesLauncher.launch(arrayOf("image/*")) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("إضافة صور (${imageItems.size})", fontSize = 12.sp)
                    }
                    FilledTonalButton(
                        onClick = launchDocumentScanner,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF1E293B),
                            contentColor = Color(0xFF34D399)
                        )
                    ) {
                        Icon(Icons.Rounded.DocumentScanner, contentDescription = "مسح بالكاميرا", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("مسح", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { showImgOptions = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = "خيارات", tint = BrandBlue, modifier = Modifier.size(18.dp))
                    }
                    if (imageItems.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { imageItems.clear() },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "مسح", tint = Color(0xFFF87171), modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (imageItems.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "أضف صوراً للدمج بدقة أصلية",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    } else {
                        itemsIndexed(imageItems, key = { _, it -> it.id }) { idx, item ->
                            StudioImageRow(
                                index = idx,
                                total = imageItems.size,
                                item = item,
                                onMoveUp = {
                                    if (idx > 0) {
                                        val tmp = imageItems.removeAt(idx)
                                        imageItems.add(idx - 1, tmp)
                                    }
                                },
                                onMoveDown = {
                                    if (idx < imageItems.size - 1) {
                                        val tmp = imageItems.removeAt(idx)
                                        imageItems.add(idx + 1, tmp)
                                    }
                                },
                                onRotate = {
                                    imageItems[idx] = item.copy(rotationDeg = (item.rotationDeg + 90) % 360)
                                },
                                onRemove = { imageItems.removeAt(idx) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = imageItems.isNotEmpty() && !isProcessing,
                        onClick = {
                            isProcessing = true
                            progressLabel = "جارٍ إنشاء PDF بدون فقدان جودة..."
                            scope.launch {
                                runCatching {
                                    val out = getOutputFile(outputBaseName, "pdf")
                                    DocumentStudioEngine.mergeImagesToPdf(
                                        context = context,
                                        images = imageItems.toList(),
                                        outputFile = out,
                                        pageSizeMode = pageSizeMode,
                                        addPageNumbers = addPageNumbers,
                                        watermarkText = watermarkText
                                    ) { cur, tot ->
                                        progressLabel = "دمج الصورة $cur من $tot..."
                                    }
                                }.onSuccess { file ->
                                    lastOutputFile = file
                                    onMessage("تم إنشاء ملف PDF بنجاح (${ArabicText.formatBytes(file.length())}).")
                                }.onFailure { e ->
                                    onMessage("تعذّر إنشاء PDF: ${e.localizedMessage ?: "خطأ"}")
                                }
                                isProcessing = false
                            }
                        },
                        modifier = Modifier.weight(1.3f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إنشاء PDF خام", fontSize = 12.sp)
                    }
                    Button(
                        enabled = imageItems.isNotEmpty() && !isProcessing,
                        onClick = {
                            isProcessing = true
                            progressLabel = "جارٍ إنشاء ZIP خام..."
                            scope.launch {
                                runCatching {
                                    val out = getOutputFile(outputBaseName, "zip")
                                    DocumentStudioEngine.bundleImagesToZip(
                                        context = context,
                                        images = imageItems.toList(),
                                        outputFile = out
                                    ) { cur, tot ->
                                        progressLabel = "تجميع الصورة $cur من $tot..."
                                    }
                                }.onSuccess { file ->
                                    lastOutputFile = file
                                    onMessage("تم إنشاء أرشيف ZIP بنجاح (${ArabicText.formatBytes(file.length())}).")
                                }.onFailure { e ->
                                    onMessage("تعذّر إنشاء ZIP: ${e.localizedMessage ?: "خطأ"}")
                                }
                                isProcessing = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("ZIP خام", fontSize = 12.sp)
                    }
                }
            }

            // TAB 1: Merge PDFs
            1 -> {
                Button(
                    onClick = { pickMergePdfsLauncher.launch(arrayOf("application/pdf")) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("إضافة ملفات PDF للدمج (${pdfMergeItems.size})", fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mergePdfName,
                    onValueChange = { mergePdfName = it },
                    label = { Text("اسم الملف المدمج", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(pdfMergeItems, key = { _, it -> it.id }) { idx, pdf ->
                        Surface(color = CardDark, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = Color(0xFFEF4444))
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pdf.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${pdf.pageCount} صفحة • ${ArabicText.formatBytes(pdf.sizeBytes)}", color = TextMuted, fontSize = 10.sp)
                                }
                                IconButton(onClick = {
                                    if (idx > 0) {
                                        val tmp = pdfMergeItems.removeAt(idx)
                                        pdfMergeItems.add(idx - 1, tmp)
                                    }
                                }) { Icon(Icons.Rounded.ArrowUpward, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) }
                                IconButton(onClick = { pdfMergeItems.removeAt(idx) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = pdfMergeItems.size >= 2 && !isProcessing,
                    onClick = {
                        isProcessing = true
                        progressLabel = "جارٍ دمج ملفات PDF..."
                        scope.launch {
                            runCatching {
                                val out = getOutputFile(mergePdfName, "pdf")
                                DocumentStudioEngine.mergePdfs(context, pdfMergeItems.toList(), out)
                            }.onSuccess { file ->
                                lastOutputFile = file
                                onMessage("تم دمج ملفات PDF بنجاح (${ArabicText.formatBytes(file.length())}).")
                            }.onFailure { e ->
                                onMessage("تعذّر الدمج: ${e.localizedMessage ?: "خطأ"}")
                            }
                            isProcessing = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.MergeType, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("دمج الآن بدون فقدان جودة")
                }
            }

            // TAB 2: Edit / Split / Rotate PDF
            2 -> {
                var showCompressDialog by remember { mutableStateOf(false) }
                var compressLevel by remember { mutableStateOf(DocumentStudioEngine.PdfCompressLevel.BALANCED) }
                var showProtectDialog by remember { mutableStateOf(false) }
                var protectUnlockMode by remember { mutableStateOf(false) }
                var pdfPassword by remember { mutableStateOf("") }
                var showExportImgDialog by remember { mutableStateOf(false) }
                var exportAsPng by remember { mutableStateOf(false) }

                if (showCompressDialog && editPdfUri != null) {
                    AlertDialog(
                        onDismissRequest = { showCompressDialog = false },
                        containerColor = CardDark,
                        title = { Text("ضغط حجم PDF", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("اختر مستوى الضغط المناسب:", color = TextSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    DocumentStudioEngine.PdfCompressLevel.entries.forEach { lvl ->
                                        FilterChip(
                                            selected = compressLevel == lvl,
                                            onClick = { compressLevel = lvl },
                                            label = { Text(lvl.labelAr, fontSize = 11.sp) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !isProcessing,
                                onClick = {
                                    showCompressDialog = false
                                    isProcessing = true
                                    progressLabel = "جارٍ ضغط المستند..."
                                    scope.launch {
                                        runCatching {
                                            val origSize = DocumentStudioEngine.queryFileMeta(context, editPdfUri!!).second
                                            val base = editPdfName.removeSuffix(".pdf") + "_compressed"
                                            val out = getOutputFile(base, "pdf")
                                            DocumentStudioEngine.compressPdf(context, editPdfUri!!, compressLevel, out) { c, t ->
                                                progressLabel = "ضغط صفحة $c من $t..."
                                            }
                                            out to origSize
                                        }.onSuccess { (file, origSize) ->
                                            lastOutputFile = file
                                            val pct = if (origSize > 0L) ((1.0 - file.length().toDouble() / origSize) * 100).toInt().coerceIn(0, 99) else 0
                                            onMessage("تم الضغط إلى ${ArabicText.formatBytes(file.length())} (توفير ~$pct%) ✓")
                                        }.onFailure { e ->
                                            onMessage("تعذّر الضغط: ${e.localizedMessage ?: "خطأ"}")
                                        }
                                        isProcessing = false
                                    }
                                }
                            ) { Text("ضغط الآن", color = Color(0xFF34D399), fontWeight = FontWeight.Bold) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showCompressDialog = false }) { Text("إلغاء", color = TextMuted) }
                        }
                    )
                }

                if (showProtectDialog && editPdfUri != null) {
                    AlertDialog(
                        onDismissRequest = { showProtectDialog = false },
                        containerColor = CardDark,
                        title = { Text("حماية وفك قفل PDF", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    FilterChip(
                                        selected = !protectUnlockMode,
                                        onClick = { protectUnlockMode = false },
                                        label = { Text("قفل بكلمة سر", fontSize = 11.5.sp) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilterChip(
                                        selected = protectUnlockMode,
                                        onClick = { protectUnlockMode = true },
                                        label = { Text("فك القفل", fontSize = 11.5.sp) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    OutlinedTextField(
                                        value = pdfPassword,
                                        onValueChange = { pdfPassword = it },
                                        label = { Text(if (protectUnlockMode) "كلمة المرور الحالية" else "كلمة المرور الجديدة", fontSize = 11.5.sp) },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        modifier = Modifier.fillMaxWidth(),
                                        textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 13.sp)
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !isProcessing && pdfPassword.isNotBlank(),
                                onClick = {
                                    val pwd = pdfPassword
                                    val isUnlock = protectUnlockMode
                                    showProtectDialog = false
                                    pdfPassword = ""
                                    isProcessing = true
                                    progressLabel = if (isUnlock) "جارٍ فك قفل المستند..." else "جارٍ تشفير وحماية المستند..."
                                    scope.launch {
                                        runCatching {
                                            val suffix = if (isUnlock) "_unlocked" else "_locked"
                                            val out = getOutputFile(editPdfName.removeSuffix(".pdf") + suffix, "pdf")
                                            if (isUnlock) {
                                                DocumentStudioEngine.unlockPdf(context, editPdfUri!!, pwd, out)
                                            } else {
                                                DocumentStudioEngine.protectPdf(context, editPdfUri!!, pwd, out)
                                            }
                                        }.onSuccess { file ->
                                            lastOutputFile = file
                                            onMessage(if (isUnlock) "تم فك القفل وحفظ نسخة مفتوحة ✓" else "تم قفل المستند بكلمة مرور (128-bit) ✓")
                                        }.onFailure { e ->
                                            onMessage("تعذّرت العملية: ${e.localizedMessage ?: "تأكد من كلمة المرور"}")
                                        }
                                        isProcessing = false
                                    }
                                }
                            ) { Text(if (protectUnlockMode) "فك القفل" else "قفل الآن", color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showProtectDialog = false }) { Text("إلغاء", color = TextMuted) }
                        }
                    )
                }

                if (showExportImgDialog && editPdfUri != null) {
                    val selIndices: List<Int> = editPages.filter { it.selected }.map { it.sourcePageIndex }
                    val countToExport = if (selIndices.isNotEmpty()) selIndices.size else editPages.size
                    AlertDialog(
                        onDismissRequest = { showExportImgDialog = false },
                        containerColor = CardDark,
                        title = { Text("تصدير الصفحات كصور", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("سيتم حفظ $countToExport صفحة في معرض الهاتف (Pictures/IktifaExports).", color = TextSecondary, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    FilterChip(selected = !exportAsPng, onClick = { exportAsPng = false }, label = { Text("JPG (خفيف)", fontSize = 11.5.sp) }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = exportAsPng, onClick = { exportAsPng = true }, label = { Text("PNG (دقة عالية)", fontSize = 11.5.sp) }, modifier = Modifier.weight(1f))
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !isProcessing,
                                onClick = {
                                    showExportImgDialog = false
                                    isProcessing = true
                                    progressLabel = "جارٍ تصدير الصفحات كصور..."
                                    scope.launch {
                                        runCatching {
                                            DocumentStudioEngine.exportPdfPagesToImages(
                                                context = context,
                                                pdfUri = editPdfUri!!,
                                                docBaseName = editPdfName,
                                                pageIndices = selIndices,
                                                asPng = exportAsPng
                                            ) { c, t -> progressLabel = "تصدير صورة $c من $t..." }
                                        }.onSuccess { cnt ->
                                            onMessage("تم حفظ $cnt صورة في معرض الصور (IktifaExports) ✓")
                                        }.onFailure { e ->
                                            onMessage("تعذّر التصدير: ${e.localizedMessage ?: "خطأ"}")
                                        }
                                        isProcessing = false
                                    }
                                }
                            ) { Text("تصدير الآن", color = BrandBlue, fontWeight = FontWeight.Bold) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showExportImgDialog = false }) { Text("إلغاء", color = TextMuted) }
                        }
                    )
                }

                Button(
                    onClick = { pickEditPdfLauncher.launch(arrayOf("application/pdf")) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (editPdfName.isBlank()) "اختر ملف PDF للتعديل والأدوات" else editPdfName, maxLines = 1, fontSize = 12.sp, overflow = TextOverflow.Ellipsis)
                }
                if (editPdfUri != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { showCompressDialog = true },
                            enabled = !isProcessing && editPages.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Compress, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("ضغط", color = Color(0xFF34D399), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                protectUnlockMode = editPages.isEmpty()
                                showProtectDialog = true
                            },
                            enabled = !isProcessing,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("قفل/فك", color = Color(0xFFFBBF24), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { showExportImgDialog = true },
                            enabled = !isProcessing && editPages.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Collections, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("لصور", color = BrandBlue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (editPdfUri != null && editPages.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = rangeInput,
                            onValueChange = { rangeInput = it },
                            label = { Text("نطاق مثل 1-3, 5", fontSize = 10.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.sp)
                        )
                        Button(onClick = {
                            val selectedNums = parsePageRanges(rangeInput, editPages.size)
                            if (selectedNums.isNotEmpty()) {
                                for (i in editPages.indices) {
                                    editPages[i] = editPages[i].copy(selected = (i + 1) in selectedNums)
                                }
                            }
                        }, shape = RoundedCornerShape(8.dp)) { Text("تحديد", fontSize = 11.sp) }
                        OutlinedButton(onClick = {
                            for (i in editPages.indices) {
                                editPages[i] = editPages[i].copy(selected = true)
                            }
                        }, shape = RoundedCornerShape(8.dp)) { Text("الكل", fontSize = 11.sp) }
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        gridItemsIndexed(editPages) { idx, spec ->
                            EditPdfPageTile(
                                pdfUri = editPdfUri!!,
                                spec = spec,
                                onToggleSelect = { editPages[idx] = spec.copy(selected = !spec.selected) },
                                onRotate = { editPages[idx] = spec.copy(rotationDeg = (spec.rotationDeg + 90) % 360) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        enabled = editPages.any { it.selected } && !isProcessing,
                        onClick = {
                            isProcessing = true
                            progressLabel = "جارٍ استخراج وبناء PDF الجديد..."
                            scope.launch {
                                runCatching {
                                    val base = editPdfName.removeSuffix(".pdf") + "_edited"
                                    val out = getOutputFile(base, "pdf")
                                    DocumentStudioEngine.rebuildPdfWithPages(context, editPdfUri!!, editPages.toList(), out)
                                }.onSuccess { file ->
                                    lastOutputFile = file
                                    onMessage("تم حفظ المستند المعدّل (${ArabicText.formatBytes(file.length())}).")
                                }.onFailure { e ->
                                    onMessage("تعذّر التعديل: ${e.localizedMessage ?: "خطأ"}")
                                }
                                isProcessing = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCut, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("حفظ الصفحات المحددة (${editPages.count { it.selected }})")
                    }
                }
            }

            // TAB 3: Iktifa Local Library & Recent Documents
            3 -> {
                fun loadStudioFiles(): List<File> {
                    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "IktifaStudio")
                    if (!dir.exists()) return emptyList()
                    return dir.listFiles()?.filter { it.isFile && (it.name.endsWith(".pdf", true) || it.name.endsWith(".zip", true)) }
                        ?.sortedByDescending { it.lastModified() }
                        .orEmpty()
                }
                var libraryMode by rememberSaveable { mutableIntStateOf(0) } // 0=IktifaStudio, 1=Recent
                var studioFiles by remember { mutableStateOf(loadStudioFiles()) }
                var recentDocs by remember { mutableStateOf(RecentDocumentsStore.list(context)) }
                LaunchedEffect(subTab, lastOutputFile) {
                    studioFiles = loadStudioFiles()
                    recentDocs = RecentDocumentsStore.list(context)
                }

                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { pickViewerPdfLauncher.launch(arrayOf("application/pdf")) },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("فتح PDF", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        if (libraryMode == 1 && recentDocs.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    RecentDocumentsStore.clear(context)
                                    recentDocs = emptyList()
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = "مسح السجل", tint = Color(0xFFF87171), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = libraryMode == 0,
                            onClick = { libraryMode = 0; studioFiles = loadStudioFiles() },
                            label = { Text("ملفات إكتفاء (${studioFiles.size})", fontSize = 11.5.sp) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = libraryMode == 1,
                            onClick = { libraryMode = 1; recentDocs = RecentDocumentsStore.list(context) },
                            label = { Text("الأخيرة (${recentDocs.size})", fontSize = 11.5.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (libraryMode == 0) {
                        if (studioFiles.isEmpty()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.FolderSpecial, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(46.dp))
                                    Text("لا توجد ملفات محفوظة في إكتفاء بعد", color = TextMuted, fontSize = 12.5.sp)
                                }
                            }
                        } else {
                            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(studioFiles, key = { _, f -> f.absolutePath }) { _, f ->
                                    val isPdf = f.name.endsWith(".pdf", true)
                                    Surface(
                                        color = CardDark,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                if (isPdf) {
                                                    onOpenPdfViewer(fileToContentUri(f), f.name)
                                                } else {
                                                    shareFile(f)
                                                }
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                if (isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.FolderZip,
                                                contentDescription = null,
                                                tint = if (isPdf) Color(0xFFF87171) else Color(0xFFFBBF24),
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(f.name, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(ArabicText.formatBytes(f.length()), color = TextMuted, fontSize = 11.sp)
                                            }
                                            IconButton(onClick = { onUploadFileToDrive(fileToContentUri(f)) }, modifier = Modifier.size(30.dp)) {
                                                Icon(Icons.Rounded.CloudUpload, contentDescription = "درايف", tint = BrandBlue, modifier = Modifier.size(17.dp))
                                            }
                                            IconButton(onClick = { shareFile(f) }, modifier = Modifier.size(30.dp)) {
                                                Icon(Icons.Rounded.Share, contentDescription = "مشاركة", tint = Color(0xFF34D399), modifier = Modifier.size(17.dp))
                                            }
                                            IconButton(
                                                onClick = {
                                                    runCatching { f.delete() }
                                                    studioFiles = loadStudioFiles()
                                                    onMessage("تم حذف ${f.name}")
                                                },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف", tint = Color(0xFFF87171), modifier = Modifier.size(17.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (recentDocs.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.MenuBook, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(46.dp))
                                Text("لا توجد مستندات حديثة", color = TextMuted, fontSize = 12.5.sp)
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(recentDocs, key = { _, d -> d.uriString }) { _, doc ->
                                Surface(
                                    color = CardDark,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            runCatching {
                                                onOpenPdfViewer(Uri.parse(doc.uriString), doc.title)
                                            }.onFailure {
                                                onMessage("تعذّر فتح المستند، قد يكون نُقل أو حُذف.")
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(22.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(doc.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (doc.pageCount > 0) {
                                                Text("صفحة ${doc.lastPage + 1} من ${doc.pageCount}", color = BrandBlue, fontSize = 11.sp)
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                RecentDocumentsStore.remove(context, doc.uriString)
                                                recentDocs = RecentDocumentsStore.list(context)
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Rounded.Close, contentDescription = "إزالة", tint = TextMuted, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Result Action Dialog after creating PDF / ZIP
    lastOutputFile?.let { file ->
        val isPdf = file.name.endsWith(".pdf", ignoreCase = true)
        AlertDialog(
            onDismissRequest = { lastOutputFile = null },
            containerColor = CardDark,
            title = { Text("تم إنشاء الملف بنجاح ✅", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(file.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("الحجم: ${ArabicText.formatBytes(file.length())}", color = TextMuted, fontSize = 12.sp)
                    Text("تم الحفظ بجودة أصلية بدون إعادة ضغط الصور.", color = Color(0xFF34D399), fontSize = 11.sp)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isPdf) {
                        TextButton(onClick = {
                            val u = fileToContentUri(file)
                            lastOutputFile = null
                            onOpenPdfViewer(u, file.name)
                        }) { Text("عرض", color = BrandBlue) }
                    }
                    TextButton(onClick = {
                        val u = fileToContentUri(file)
                        lastOutputFile = null
                        onUploadFileToDrive(u)
                    }) { Text("رفع لدرايف", color = Color(0xFF10B981)) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val u = fileToContentUri(file)
                    val mime = if (isPdf) "application/pdf" else "application/zip"
                    runCatching {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, u)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "مشاركة الملف"))
                    }
                    lastOutputFile = null
                }) { Text("مشاركة", color = Color(0xFFFBBF24)) }
            }
        )
    }


}

@Composable
private fun StudioImageRow(
    index: Int,
    total: Int,
    item: StudioImageItem,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRotate: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(item.uri, item.rotationDeg) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.uri, item.rotationDeg) {
        thumb = withContext(Dispatchers.IO) {
            DocumentStudioEngine.decodeThumbnail(context, item.uri, maxSidePx = 160, rotationDeg = item.rotationDeg)
        }
    }
    Surface(color = CardDark, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (thumb != null) {
                    Image(bitmap = thumb!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Text(
                    text = "${index + 1}",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).background(Color(0xAA000000)).padding(horizontal = 4.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dim = if (item.width > 0 && item.height > 0) "${item.width}×${item.height} • " else ""
                Text("$dim${ArabicText.formatBytes(item.sizeBytes)}", color = TextMuted, fontSize = 10.sp)
            }
            IconButton(onClick = onRotate, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.RotateRight, contentDescription = "تدوير", tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onMoveUp, enabled = index > 0, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.ArrowUpward, contentDescription = "لأعلى", tint = if (index > 0) Color.White else TextMuted, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onMoveDown, enabled = index < total - 1, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.ArrowDownward, contentDescription = "لأسفل", tint = if (index < total - 1) Color.White else TextMuted, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "حذف", tint = Color(0xFFF87171), modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun EditPdfPageTile(
    pdfUri: Uri,
    spec: StudioPdfPageSpec,
    onToggleSelect: () -> Unit,
    onRotate: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(pdfUri, spec.sourcePageIndex) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pdfUri, spec.sourcePageIndex) {
        thumb = withContext(Dispatchers.IO) {
            DocumentStudioEngine.renderPdfPageBitmap(context, pdfUri, spec.sourcePageIndex, targetWidthPx = 220)
        }
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CardDark)
            .border(2.dp, if (spec.selected) BrandBlue else Color(0xFF334155), RoundedCornerShape(10.dp))
            .clickable(onClick = onToggleSelect)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1E293B))) {
            if (thumb != null) {
                Image(bitmap = thumb!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = spec.rotationDeg.toFloat() })
            }
            Icon(
                if (spec.selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (spec.selected) BrandBlue else TextMuted,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("ص ${spec.sourcePageIndex + 1}", color = Color.White, fontSize = 10.sp)
            IconButton(onClick = onRotate, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.RotateRight, contentDescription = "تدوير", tint = Color(0xFF60A5FA), modifier = Modifier.size(16.dp))
            }
        }
    }
}

private fun parsePageRanges(input: String, maxPages: Int): Set<Int> {
    val result = mutableSetOf<Int>()
    input.split(',', '،', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
        if (token.contains('-')) {
            val parts = token.split('-')
            val a = parts.getOrNull(0)?.toIntOrNull()
            val b = parts.getOrNull(1)?.toIntOrNull()
            if (a != null && b != null) {
                val lo = minOf(a, b).coerceAtLeast(1)
                val hi = maxOf(a, b).coerceAtMost(maxPages)
                for (p in lo..hi) result.add(p)
            }
        } else {
            val n = token.toIntOrNull()
            if (n != null && n in 1..maxPages) result.add(n)
        }
    }
    return result
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
