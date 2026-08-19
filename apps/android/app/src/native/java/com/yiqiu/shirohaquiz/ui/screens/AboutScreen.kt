package com.yiqiu.shirohaquiz.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yiqiu.shirohaquiz.BuildConfig
import com.yiqiu.shirohaquiz.ui.components.ActionPillButton
import com.yiqiu.shirohaquiz.ui.components.GlassCard
import com.yiqiu.shirohaquiz.ui.components.ShirohaHeader
import com.yiqiu.shirohaquiz.ui.theme.ShirohaSpacing
import com.yiqiu.shirohaquiz.update.AppRelease
import com.yiqiu.shirohaquiz.update.AppUpdateManager
import com.yiqiu.shirohaquiz.update.InstallRequestResult
import com.yiqiu.shirohaquiz.update.UpdateCheckResult
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun AboutScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var updateStatus by remember { mutableStateOf("正在检查 GitHub Release…") }
    var availableRelease by remember { mutableStateOf<AppRelease?>(null) }
    var pendingApk by remember { mutableStateOf<File?>(null) }
    var updateBusy by remember { mutableStateOf(false) }

    suspend fun refreshUpdate() {
        updateBusy = true
        updateStatus = "正在检查 GitHub Release…"
        availableRelease = null
        when (val result = AppUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME)) {
            is UpdateCheckResult.Available -> {
                availableRelease = result.release
                updateStatus = "发现新版本 ${result.release.tagName}"
            }
            UpdateCheckResult.Current -> updateStatus = "当前已经是最新版本。"
            is UpdateCheckResult.Failure -> updateStatus = result.message
        }
        updateBusy = false
    }

    fun requestInstall(file: File) {
        when (val result = AppUpdateManager.requestInstall(context, file)) {
            InstallRequestResult.Started -> {
                pendingApk = null
                updateStatus = "已打开系统安装器，请确认更新。"
            }
            InstallRequestResult.PermissionRequired -> {
                pendingApk = file
                updateStatus = "请允许 Shiroha Quiz 安装未知应用，返回后点“继续安装”。"
                AppUpdateManager.openInstallPermissionSettings(context)
            }
            is InstallRequestResult.Failure -> updateStatus = result.message
        }
    }

    LaunchedEffect(Unit) {
        refreshUpdate()
    }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ShirohaSpacing.Xl, vertical = ShirohaSpacing.Sm),
        verticalArrangement = Arrangement.spacedBy(ShirohaSpacing.Lg)
    ) {
        ShirohaHeader(
            kicker = "About",
            title = "关于 Shiroha Quiz",
            subtitle = "我是 Shiroha，欢迎关注。"
        )

        GlassCard {
            Text(
                text = "项目地址",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "https://github.com/xuebing0229/shiroha-quiz",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            ActionPillButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                text = "打开 GitHub 项目页",
                primary = true,
                modifier = Modifier.height(42.dp),
                onClick = { uriHandler.openUri("https://github.com/xuebing0229/shiroha-quiz") }
            )
        }

        GlassCard {
            Text(
                text = "应用更新",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "当前版本：${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = updateStatus,
                style = MaterialTheme.typography.bodyMedium,
                color = if (availableRelease != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            availableRelease?.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            val release = availableRelease
            ActionPillButton(
                icon = if (release == null) Icons.Rounded.Refresh else Icons.Rounded.Download,
                text = when {
                    updateBusy -> "请稍候…"
                    release != null -> "下载并安装 ${release.tagName}"
                    else -> "重新检查更新"
                },
                primary = release != null,
                modifier = Modifier.height(42.dp),
                onClick = {
                    if (updateBusy) return@ActionPillButton
                    if (release == null) {
                        scope.launch { refreshUpdate() }
                    } else {
                        scope.launch {
                            updateBusy = true
                            updateStatus = "正在下载 ${release.tagName}…"
                            runCatching {
                                AppUpdateManager.downloadApk(context, release) { }
                            }.onSuccess { file ->
                                requestInstall(file)
                            }.onFailure { error ->
                                updateStatus = error.message ?: "下载更新失败，请稍后重试。"
                            }
                            updateBusy = false
                        }
                    }
                }
            )
            pendingApk?.let { file ->
                Spacer(Modifier.height(8.dp))
                ActionPillButton(
                    icon = Icons.Rounded.Download,
                    text = "继续安装",
                    primary = false,
                    modifier = Modifier.height(42.dp),
                    onClick = { requestInstall(file) }
                )
            }
        }

        GlassCard {
            Text(
                text = "项目说明",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Shiroha Quiz 是一个面向本地题库导入、练习、考试、错题复习和学习记录管理的刷题工具。原生安卓版本重点优化移动端操作体验、题库核对和本地数据管理。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        GlassCard {
            Text(
                text = "开源与数据",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "题库、错题本和学习记录默认保存在本机。发布包不应包含用户本地导入数据。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        ActionPillButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            text = "返回设置",
            primary = false,
            modifier = Modifier.height(42.dp),
            onClick = onBack
        )
    }
}
