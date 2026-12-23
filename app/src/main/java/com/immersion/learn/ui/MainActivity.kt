package com.immersion.learn.ui
import com.immersion.learn.R
import androidx.compose.ui.res.stringResource

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.immersion.learn.AppPermissions
import com.immersion.learn.AppPreferences
import com.immersion.learn.OverlayCaptionService
import com.immersion.learn.YouTubeUrlParser
import com.immersion.learn.data.StudyDatabase
import com.immersion.learn.data.VocabularyEntry
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 浅色双 Tab 主界面：顶部白底标题 + 动态权限横幅 + 权限弹窗 + 生词本/模型下载 + 底部双导航。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        com.immersion.learn.App.postQuickStartNotification(this)
        setContent {
            ImmersionTheme {
                MainScreen()
            }
        }
    }
}

private val BgColor = Color(0xFFF8FAFC)
private val TextDark = Color(0xFF0F172A)
private val Slate500 = Color(0xFF64748B)
private val Slate400 = Color(0xFF94A3B8)
private val BorderColor = Color(0xFFE2E8F0)

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val dao = remember { StudyDatabase.get(context).vocabularyDao() }
    val words by remember { dao.observeAll() }.collectAsState(initial = emptyList<VocabularyEntry>())

    val scope = rememberCoroutineScope()
    var clipboardVideoId by remember { mutableStateOf<String?>(null) }
    var clipboardLink by remember { mutableStateOf<String?>(null) }
    var dismissedLink by remember { mutableStateOf<String?>(null) }
    fun checkClipboard() {
        scope.launch {
            // Android 10+ only allows clipboard reads while focused; wait a beat after resume.
            delay(300)
            val text = runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(context)?.toString()
            }.getOrNull() ?: return@launch
            val videoId = YouTubeUrlParser.parseVideoId(text) ?: return@launch
            if (text != dismissedLink) {
                clipboardLink = text
                clipboardVideoId = videoId
            }
        }
    }

    var overlayGranted by remember { mutableStateOf(AppPermissions.hasOverlay(context)) }
    var notificationGranted by remember { mutableStateOf(AppPermissions.hasNotificationAccess(context)) }
    fun refreshPermissions() {
        overlayGranted = AppPermissions.hasOverlay(context)
        notificationGranted = AppPermissions.hasNotificationAccess(context)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START) {
                refreshPermissions()
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                checkClipboard()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var tab by rememberSaveable { mutableStateOf(0) }
    var showPermModal by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var maskMode by rememberSaveable { mutableStateOf(false) }
    var revealed by rememberSaveable { mutableStateOf(listOf<String>()) }

    val openOverlaySettings: () -> Unit = {
        Toast.makeText(context, R.string.toast_opening_settings, Toast.LENGTH_SHORT).show()
        runCatching { context.startActivity(AppPermissions.overlaySettingsIntent(context)) }
            .onFailure { Toast.makeText(context, R.string.toast_open_overlay_settings_failed, Toast.LENGTH_SHORT).show() }
    }
    val openNotificationSettings: () -> Unit = {
        Toast.makeText(context, R.string.toast_opening_settings, Toast.LENGTH_SHORT).show()
        runCatching { context.startActivity(AppPermissions.notificationListenerSettingsIntent()) }
            .onFailure { Toast.makeText(context, R.string.toast_open_notification_settings_failed, Toast.LENGTH_SHORT).show() }
    }

    val startClipboardStudy: () -> Unit = {
        val videoId = clipboardVideoId
        if (videoId != null) {
            if (!AppPermissions.allGranted(context)) {
                Toast.makeText(context, R.string.toast_enable_permissions_first, Toast.LENGTH_LONG).show()
            } else {
                runCatching {
                    AppPreferences(context).promotePendingEngine()
                    OverlayCaptionService.begin(context, videoId)
                }.onFailure {
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_start_service_failed, it.message ?: context.getString(R.string.unknown_error)),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                dismissedLink = clipboardLink
                clipboardVideoId = null
                clipboardLink = null
            }
        }
    }

    BackHandler(enabled = showPermModal) {
        showPermModal = false
        refreshPermissions()
    }

    Box(modifier = Modifier.fillMaxSize().background(BgColor)) {
        Scaffold(
            containerColor = BgColor,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .statusBarsPadding()
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "IMEI",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.4).sp,
                            color = TextDark
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFF1F5F9))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.header_tabs),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF475569)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PermissionBanner(
                        overlayGranted = overlayGranted,
                        notificationGranted = notificationGranted,
                        onClick = { showPermModal = true }
                    )
                }
            },
            bottomBar = {
                BottomNavBar(
                    selectedTab = tab,
                    vocabCount = words.size,
                    onSelect = { tab = it }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(BgColor)
            ) {
                if (clipboardVideoId != null) {
                    ClipboardLinkCard(
                        onStart = startClipboardStudy,
                        onDismiss = {
                            dismissedLink = clipboardLink
                            clipboardVideoId = null
                            clipboardLink = null
                        }
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                when (tab) {
                    0 -> VocabScreen(
                        words = words,
                        query = query,
                        onQueryChange = { query = it },
                        maskMode = maskMode,
                        onMaskModeChange = {
                            maskMode = it
                            revealed = emptyList()
                        },
                        revealed = revealed,
                        onRevealedChange = { revealed = it }
                    )
                    else -> ModelScreen()
                }
                }
            }
        }

        if (showPermModal) {
            PermissionModal(
                overlayGranted = overlayGranted,
                notificationGranted = notificationGranted,
                onOpenOverlay = openOverlaySettings,
                onOpenNotification = openNotificationSettings,
                onClose = {
                    showPermModal = false
                    refreshPermissions()
                }
            )
        }
    }
}

@Composable
private fun ClipboardLinkCard(
    onStart: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFFEEF2FF))
            .border(1.dp, Color(0xFFC7D2FE), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.clipboard_link_detected),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = TextDark,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF4F46E5))
                .clickable(onClick = onStart)
                .padding(horizontal = 14.dp, vertical = 7.dp)
        ) {
            Text(
                text = stringResource(R.string.clipboard_start_study),
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.size(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Text(
                text = stringResource(R.string.clipboard_dismiss),
                color = Slate500,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun PermissionBanner(
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    onClick: () -> Unit
) {
    val count = (if (overlayGranted) 1 else 0) + (if (notificationGranted) 1 else 0)
    val allOk = overlayGranted && notificationGranted
    val bg = if (allOk) Color(0xFFECFDF5) else Color(0xFFFFFBEB)
    val border = if (allOk) Color(0xFFA7F3D0) else Color(0xFFFDE68A)
    val circleColor = if (allOk) Color(0xFF10B981) else Color(0xFFF59E0B)
    val titleColor = if (allOk) Color(0xFF064E3B) else Color(0xFF78350F)
    val subColor = if (allOk) Color(0xFF047857) else Color(0xFFB45309)
    val title = if (allOk) stringResource(R.string.banner_ready_title) else stringResource(R.string.banner_missing_title, 2 - count)
    val subtitle = stringResource(if (allOk) R.string.banner_ready_subtitle else R.string.banner_missing_subtitle)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(circleColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (allOk) {
                CheckMarkIcon(modifier = Modifier.size(15.dp), strokeWidth = 2.6.dp)
            } else {
                WarningIcon(modifier = Modifier.size(16.dp), strokeWidth = 2.2.dp)
            }
        }
        Spacer(modifier = Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                lineHeight = 16.sp
            )
            Text(
                text = subtitle,
                fontSize = 10.sp,
                color = subColor,
                modifier = Modifier.padding(top = 2.dp),
                lineHeight = 14.sp
            )
        }
    }
}

@Composable
private fun BottomNavBar(
    selectedTab: Int,
    vocabCount: Int,
    onSelect: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White)
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xCCE2E8F0))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavItem(
                selected = selectedTab == 0,
                label = stringResource(R.string.tab_vocabulary),
                badge = vocabCount.toString(),
                onClick = { onSelect(0) }
            ) {
                BookIcon(
                    modifier = Modifier.size(20.dp),
                    color = if (selectedTab == 0) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                    strokeWidth = 1.9.dp
                )
            }
            NavItem(
                selected = selectedTab == 1,
                label = stringResource(R.string.tab_models),
                badge = null,
                onClick = { onSelect(1) }
            ) {
                DownloadIcon(
                    modifier = Modifier.size(20.dp),
                    color = if (selectedTab == 1) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                    strokeWidth = 1.9.dp
                )
            }
        }
    }
}

@Composable
private fun NavItem(
    selected: Boolean,
    label: String,
    badge: String?,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val tint = if (selected) Color(0xFF4F46E5) else Color(0xFF94A3B8)
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(modifier = Modifier.size(20.dp)) {
            Box(modifier = Modifier.align(Alignment.Center)) { icon() }
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 10.dp, y = (-6).dp)
                        .height(16.dp)
                        .widthIn(min = 16.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF4F46E5))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint
        )
    }
}

@Composable
private fun PermissionModal(
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    onOpenOverlay: () -> Unit,
    onOpenNotification: () -> Unit,
    onClose: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x800F172A))
            .clickable(interactionSource = interaction, indication = null) { onClose() }
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* 拦截点击，避免关闭弹窗 */ }
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.perm_modal_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextDark
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "✕", fontSize = 13.sp, color = Slate400)
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            val permExplain1 = stringResource(R.string.perm_explain_1)
            val permExplainBold = stringResource(R.string.perm_explain_bold)
            val permExplain2 = stringResource(R.string.perm_explain_2)
            Text(
                text = buildAnnotatedString {
                    append(permExplain1)
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color(0xFF475569))) {
                        append(permExplainBold)
                    }
                    append(permExplain2)
                },
                fontSize = 11.sp,
                color = Slate500,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            PermissionRow(
                title = stringResource(R.string.perm_overlay_title),
                code = stringResource(R.string.perm_overlay_desc),
                granted = overlayGranted,
                onOpen = onOpenOverlay
            )
            Spacer(modifier = Modifier.height(10.dp))
            PermissionRow(
                title = stringResource(R.string.perm_notification_title),
                code = stringResource(R.string.perm_notification_desc),
                granted = notificationGranted,
                onOpen = onOpenNotification
            )
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF4F46E5))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.perm_done),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    code: String,
    granted: Boolean,
    onOpen: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFFF8FAFC))
            .border(1.dp, Color(0xCCE2E8F0), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextDark
            )
            Text(
                text = code,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = Slate500,
                modifier = Modifier.padding(top = 2.dp),
                maxLines = 2
            )
        }
        ToggleSwitch(
            checked = granted,
            onCheckedChange = { onOpen() },
            activeColor = Color(0xFF10B981)
        )
    }
}