package com.alssaedy.teledrive.ui

import android.annotation.SuppressLint
import android.content.Intent
import java.io.File
import androidx.core.content.FileProvider
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alssaedy.teledrive.BuildConfig
import com.alssaedy.teledrive.data.DriveFileItem
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.MediaFormatOption
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.data.UserSettings
import com.alssaedy.teledrive.ui.theme.*


@Composable
fun SettingsScreen(
    state: MainUiState,
    onSaveServerUrl: (String) -> Unit,
    onLinkDrive: () -> Unit,
    onUnlinkDrive: () -> Unit,
    onLinkTelegram: () -> Unit,
    onSaveSettings: (UserSettings) -> Unit,
    onAddMember: (String, String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onSaveYoutubeCookies: (String) -> Unit,
    onClearYoutubeCookies: () -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onCheckUpdatesNow: () -> Unit = {},
    onDownloadUpdate: (String) -> Unit = {},
    onPauseUpdateDownload: () -> Unit = {},
    onResumeUpdateDownload: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onOpenStudyAssistant: () -> Unit = {},
    onSignOut: () -> Unit
) {
    var memberEmail by remember { mutableStateOf("") }
    var serverUrlInput by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
    var showAdvancedServer by remember { mutableStateOf(state.serverUrl.isBlank()) }
    var showYoutubeSetup by remember { mutableStateOf(false) }
    var showWebLogin by remember { mutableStateOf(false) }
    var webLoginUrl by remember { mutableStateOf("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F") }
    var cookieCaptureError by remember { mutableStateOf<String?>(null) }
    var manualCookiesInput by remember { mutableStateOf("") }
    val settings = state.profile.settings

    if (showYoutubeSetup && showWebLogin) {
        Dialog(
            onDismissRequest = {
                showYoutubeSetup = false
                showWebLogin = false
                cookieCaptureError = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CardDark,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "تسجيل الدخول في يوتيوب (للمشرف)",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        TextButton(onClick = {
                            showWebLogin = false
                            cookieCaptureError = null
                        }) {
                            Text("رجوع", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Text(
                        "سجّل الدخول بحساب جوجل ثانوي داخل الصفحة بالأسفل حتى تظهر صورتك في يوتيوب، ثم اضغط «التقاط الكوكيز».",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                cookieCaptureError = null
                                webLoginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandBlue),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text("صفحة تسجيل الدخول", fontSize = 11.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                cookieCaptureError = null
                                webLoginUrl = "https://m.youtube.com/"
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text("الرئيسية في يوتيوب", fontSize = 11.5.sp)
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(430.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                        ) {
                            YoutubeCookieWebView(targetUrl = webLoginUrl)
                        }
                    }
                    if (!cookieCaptureError.isNullOrBlank()) {
                        Text(
                            cookieCaptureError!!,
                            color = StatusRed,
                            fontSize = 11.5.sp
                        )
                    }
                    Button(
                        onClick = {
                            val cm = CookieManager.getInstance()
                            cm.flush()
                            val raw = cm.getCookie("https://www.youtube.com").orEmpty()
                            val mRaw = cm.getCookie("https://m.youtube.com").orEmpty()
                            val map = linkedMapOf<String, String>()
                            listOf(raw, mRaw).filter { it.isNotBlank() }.forEach { chunk ->
                                chunk.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { kv ->
                                    val k = kv.substringBefore("=").trim()
                                    val v = kv.substringAfter("=").trim()
                                    if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                                }
                            }
                            val authKeys = setOf("LOGIN_INFO", "SAPISID", "__Secure-3PAPISID", "SID")
                            val isLoggedIn = map.keys.any { it in authKeys }
                            if (!isLoggedIn) {
                                cookieCaptureError = "لم يتم تسجيل الدخول بعد! سجّل الدخول بحساب جوجل داخل الصفحة أعلاه أولاً ثم أعد المحاولة."
                            } else {
                                val netscape = buildString {
                                    appendLine("# Netscape HTTP Cookie File")
                                    map.forEach { (k, v) ->
                                        appendLine(".youtube.com	TRUE	/	TRUE	2147483647	$k	$v")
                                    }
                                }
                                cookieCaptureError = null
                                onSaveYoutubeCookies(netscape)
                                showYoutubeSetup = false
                                showWebLogin = false
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("التقاط الكوكيز وحفظها الآن", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    } else if (showYoutubeSetup) {
        AlertDialog(
            onDismissRequest = { showYoutubeSetup = false; showWebLogin = false; cookieCaptureError = null },
            containerColor = CardDark,
            title = { Text("تفعيل يوتيوب السحابي (احتياطي)", style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "المحرك السحابي يعمل تلقائياً بدون كوكيز. يمكنك هنا إضافة كوكيز حساب جوجل ثانوي كطبقة احتياطية للملفات المقيدة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedButton(
                        onClick = {
                            cookieCaptureError = null
                            webLoginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
                            showWebLogin = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = AccentPillBg.copy(alpha = 0.5f), contentColor = BrandBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("فتح صفحة تسجيل الدخول في يوتيوب", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = manualCookiesInput,
                        onValueChange = { manualCookiesInput = it },
                        placeholder = { Text("أو الصق محتوى cookies.txt هنا...", fontSize = 11.5.sp, color = TextMuted) },
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentPillBorder,
                            unfocusedBorderColor = CardBorder,
                            focusedContainerColor = CardElevated,
                            unfocusedContainerColor = CardElevated,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (manualCookiesInput.trim().contains("youtube.com")) {
                        Button(
                            onClick = {
                                onSaveYoutubeCookies(manualCookiesInput.trim())
                                manualCookiesInput = ""
                                showYoutubeSetup = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("حفظ النص", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showYoutubeSetup = false; showWebLogin = false }) {
                    Text("إغلاق", color = TextMuted)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("الخدمة السحابية", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusDotLabel(if (state.serverOnline) "البوابة متصلة" else "البوابة غير متصلة", state.serverOnline)
                    TextButton(
                        onClick = { showAdvancedServer = !showAdvancedServer },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text(
                            if (showAdvancedServer) "إخفاء" else "تعديل الرابط",
                            fontSize = 11.5.sp,
                            color = BrandBlue
                        )
                    }
                }
                if (showAdvancedServer) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = { serverUrlInput = it },
                            placeholder = { Text("https://tel-drive-botapp.vercel.app", fontSize = 11.5.sp, color = TextMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentPillBorder,
                                unfocusedBorderColor = CardBorder,
                                focusedContainerColor = CardElevated,
                                unfocusedContainerColor = CardElevated,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSaveServerUrl(serverUrlInput) },
                            enabled = !state.isBusy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text("حفظ", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        item {
            Text("الحسابات", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("درايف", state.profile.driveLinked)
                        val driveDisplayEmail = state.profile.driveEmail.ifBlank { state.profile.email }
                        if (state.profile.driveLinked && driveDisplayEmail.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                driveDisplayEmail,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row {
                        if (state.profile.driveLinked) {
                            TextButton(onClick = onUnlinkDrive) {
                                Text("فصل", color = StatusRed, fontSize = 12.sp)
                            }
                        }
                        TextButton(onClick = onLinkDrive) {
                            Text(
                                if (state.profile.driveLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK,
                                fontSize = 12.sp,
                                color = BrandBlue
                            )
                        }
                    }
                }
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("تليجرام", state.profile.telegramLinked)
                        if (!state.profile.telegramUsername.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "@${state.profile.telegramUsername}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(onClick = onLinkTelegram) {
                        Text(
                            if (state.profile.telegramLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK,
                            fontSize = 12.sp,
                            color = BrandBlue
                        )
                    }
                }
            }
        }

        item {
            Text("التفضيلات", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ترتيب تلقائي حسب النوع", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.autoCategorize,
                        onCheckedChange = { onSaveSettings(settings.copy(autoCategorize = it)) }
                    )
                }
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تجنب التكرار", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.skipDuplicates,
                        onCheckedChange = { onSaveSettings(settings.copy(skipDuplicates = it)) }
                    )
                }
            }
        }

        if (state.profile.isAdmin) {
            item {
                Text("المساعد الدراسي والربط مع MEDBOT (للمشرف)", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                RefinedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenStudyAssistant),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AccentPillBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.School, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("الجدول العاجل • المنبهات • التحويل الذكي", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                                Text(
                                    "إدارة قنواتك الخاصة، منبهات المحاضرات، والتحويل الفوري لبوت MEDBOT-JS مع #سياق ووضع Dry Run.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                    }
                }
            }
            item {
                Text("يوتيوب السحابي (للمشرف)", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            StatusDotLabel(
                                if (state.youtubeCookiesConfigured) "الكوكيز الاحتياطية مفعّلة" else "الوضع التلقائي (بدون كوكيز)",
                                state.youtubeCookiesConfigured
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "يعمل تلقائياً بدون كوكيز، ويمكن إضافة كوكيز احتياطية لجميع الأصدقاء",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Row {
                            if (state.youtubeCookiesConfigured) {
                                TextButton(onClick = onClearYoutubeCookies) {
                                    Text("مسح", color = StatusRed, fontSize = 12.sp)
                                }
                            }
                            TextButton(onClick = { showYoutubeSetup = true }) {
                                Text(if (state.youtubeCookiesConfigured) "تجديد" else "إعداد", color = BrandBlue, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            item {
                Text("إدارة الأصدقاء (${state.members.size}/${state.maxMembers})", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = memberEmail,
                            onValueChange = { memberEmail = it },
                            placeholder = { Text("بريد الصديق", fontSize = 12.sp, color = TextMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentPillBorder,
                                unfocusedBorderColor = CardBorder,
                                focusedContainerColor = CardElevated,
                                unfocusedContainerColor = CardElevated,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val email = memberEmail.trim()
                                if (email.contains("@")) {
                                    onAddMember(email, "")
                                    memberEmail = ""
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text(ArabicText.BTN_ADD, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    state.members.forEach { member ->
                        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                member.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { onRemoveMember(member.email) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = StatusRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            val ctx = LocalContext.current
            val upd = state.appUpdateInfo
            val dl = state.updateDownload
            val currentVerTag = "v${BuildConfig.VERSION_NAME}"
            val showDownloadBox = dl.status != "idle" &&
                dl.status != "cancelled" &&
                !(dl.status == "completed" && dl.versionTag.equals(currentVerTag, ignoreCase = true))

            RefinedCard {
                // Header row: clean spacing, no crowding or truncated button text
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(BrandBlue.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = BrandBlue,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "تحديثات التطبيق",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "$currentVerTag",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onCheckUpdatesNow,
                        enabled = !state.isCheckingUpdates,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        if (state.isCheckingUpdates) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = BrandBlue
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            "فحص الآن",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandBlue,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "فحص التحديثات تلقائياً عند فتح التطبيق",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.autoCheckUpdates,
                        onCheckedChange = onToggleAutoCheckUpdates
                    )
                }

                if (!state.appUpdateErrorAr.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.appUpdateErrorAr, style = MaterialTheme.typography.bodySmall, color = StatusRed)
                }

                if (upd != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (upd.hasNewerVersion) StatusGreen.copy(alpha = 0.10f) else SurfaceDark,
                        border = BorderStroke(
                            1.dp,
                            if (upd.hasNewerVersion) StatusGreen.copy(alpha = 0.35f) else CardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (upd.hasNewerVersion) "يتوفر إصدار جديد ${upd.tagName}" else "أنت على أحدث إصدار (${upd.tagName})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (upd.hasNewerVersion) StatusGreen else TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (upd.publishedAt.isNotBlank()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(upd.publishedAt, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                                }
                            }
                            if (upd.hasNewerVersion && upd.releaseNotes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    upd.releaseNotes.replace("**", "").take(180),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!upd.hasNewerVersion && upd.apkUrl.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = { onDownloadUpdate("apk") },
                                        enabled = dl.status != "downloading",
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("إعادة تثبيت", fontSize = 11.5.sp, color = BrandBlue)
                                    }
                                }
                            }
                            if (upd.hasNewerVersion) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (upd.apkUrl.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (dl.status != "downloading") BrandBlue else BrandBlue.copy(alpha = 0.45f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = dl.status != "downloading") { onDownloadUpdate("apk") }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                "تحميل APK",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.Black,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                            if (upd.apkSizeBytes > 0L) {
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    formatBytesAr(upd.apkSizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.Black.copy(alpha = 0.78f),
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                                if (upd.zipUrl.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = BrandBlue.copy(alpha = 0.08f),
                                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = dl.status != "downloading") { onDownloadUpdate("zip") }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                "تحميل ZIP",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = BrandBlue,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                            if (upd.zipSizeBytes > 0L) {
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    formatBytesAr(upd.zipSizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = TextSecondary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }

                if (showDownloadBox) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceDark,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    dl.fileName.ifBlank { "تحديث إكتفاء" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                val statusLabel = when (dl.status) {
                                    "downloading" -> "جاري التحميل ${dl.percent}%"
                                    "paused" -> "متوقف مؤقتاً ${dl.percent}%"
                                    "interrupted" -> "بانتظار عودة الإنترنت ${dl.percent}%"
                                    "completed" -> "اكتمل التحميل"
                                    else -> "تعذّر التحميل"
                                }
                                Text(
                                    statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (dl.status) {
                                        "completed" -> StatusGreen
                                        "interrupted", "failed" -> StatusAmber
                                        else -> BrandBlue
                                    }
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = {
                                    if (dl.status == "completed") 1f else (dl.percent / 100f).coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (dl.status == "completed") StatusGreen else BrandBlue,
                                trackColor = CardBorder
                            )
                            Spacer(Modifier.height(4.dp))
                            val sizeLine = buildString {
                                append(formatBytesAr(dl.bytesDownloaded))
                                if (dl.totalBytes > 0L) {
                                    append(" / ")
                                    append(formatBytesAr(dl.totalBytes))
                                }
                                if (dl.status == "downloading" && dl.speedBps > 0L) {
                                    append(" • ")
                                    append(formatBytesAr(dl.speedBps))
                                    append("/ث")
                                }
                            }
                            Text(sizeLine, style = MaterialTheme.typography.labelSmall, color = TextMuted)

                            if (!dl.errorAr.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(dl.errorAr, style = MaterialTheme.typography.labelSmall, color = StatusAmber)
                            }

                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (dl.status) {
                                    "downloading" -> {
                                        OutlinedButton(
                                            onClick = onPauseUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text("إيقاف مؤقت", style = MaterialTheme.typography.labelSmall)
                                        }
                                        OutlinedButton(
                                            onClick = onCancelUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                                            modifier = Modifier.height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp)
                                        ) {
                                            Text("إلغاء", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    "paused", "interrupted", "failed" -> {
                                        Button(
                                            onClick = onResumeUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.Black),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text("استئناف التحميل", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = onCancelUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                                            modifier = Modifier.height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp)
                                        ) {
                                            Text("إلغاء", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    "completed" -> {
                                        Button(
                                            onClick = {
                                                runCatching {
                                                    val file = File(dl.savedPath)
                                                    if (!file.exists()) return@runCatching
                                                    val uri = FileProvider.getUriForFile(
                                                        ctx,
                                                        "${ctx.packageName}.fileprovider",
                                                        file
                                                    )
                                                    val mime = if (dl.format == "zip") "application/zip" else "application/vnd.android.package-archive"
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, mime)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    ctx.startActivity(intent)
                                                }
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color.Black),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text(
                                                if (dl.format == "zip") "فتح ملف ZIP" else "تثبيت التحديث الآن",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Icon(Icons.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(ArabicText.BTN_SIGN_OUT, fontSize = 13.sp)
            }
        }

        item {
            Text(
                text = "إكتفاء • الإصدار ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }
    }
}
