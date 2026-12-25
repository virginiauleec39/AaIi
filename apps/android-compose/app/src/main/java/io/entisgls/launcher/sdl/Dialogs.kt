package io.entisgls.launcher.sdl

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.entisgls.launcher.sdl.glass.Backdrop
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** Dimmed scrim plus a glass card, shared by the dialogs. */
@Composable
internal fun DialogScaffold(
    backdrop: Backdrop,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = Egls.palette
    // System back must always close the dialog (without a handler the
    // activity would finish and drop the user out of EGLS).
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            // Keep the card above the soft keyboard so its buttons stay
            // reachable while the PSB text field is focused.
            .imePadding()
            .background(if (palette.dark) androidx.compose.ui.graphics.Color(0xA6000000)
            else androidx.compose.ui.graphics.Color(0x66000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassSurface(
            backdrop = backdrop,
            modifier = Modifier
                .fillMaxWidth()
                // Swallow taps so interacting with the card does not dismiss it.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
            contentPadding = 20.dp,
            lensLift = 18.dp,
            lensCurvature = 34.dp,
        ) {
            // Scroll instead of clipping when the card is taller than the
            // space left above the keyboard.
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
        // Explicit, always visible escape hatch in the top-right corner.
        GlassButton(
            label = "关闭",
            onClick = onDismiss,
            backdrop = backdrop,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 2.dp),
        )
    }
}

/** Per-game PSB decoding key override (decimal or 0x hex; empty = automatic). */
@Composable
fun PsbKeyDialog(controller: EglsController, backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    val target = controller.selected
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(target?.id) {
        text = try {
            target?.let { PsbKeySettings.read(context, it.id) } ?: ""
        } catch (failure: IOException) {
            error = failure.message
            ""
        }
    }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("PSB 参数", size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        BasicTextField(
            value = text,
            onValueChange = { error = null; text = it.take(64) },
            singleLine = true,
            textStyle = TextStyle(color = palette.ink, fontSize = 15.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) {
                        Txt("十进制或 0x 十六进制", size = 14.sp, color = palette.dim.copy(alpha = 0.7f))
                    }
                    inner()
                }
            },
        )
        error?.let {
            Spacer(Modifier.height(6.dp))
            Txt(it, size = 12.sp, color = palette.danger, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(16.dp))
        GlassButtonRow {
            GlassButton(
                label = "保存",
                onClick = {
                    val failure = controller.savePsbKey(text)
                    if (failure == null) onDismiss() else error = failure
                },
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
                accent = true,
            )
            GlassButton(
                label = "恢复自动",
                onClick = {
                    val failure = controller.savePsbKey("")
                    if (failure == null) onDismiss() else error = failure
                },
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "取消", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * 编辑游戏 — rename the entry and replace its cover.
 *
 * The cover button opens the system photo picker (PickVisualMedia); the chosen
 * picture is copied into `files/covers/<id>.cover`, the same cache the cover
 * loader reads, so the change is immediate and survives restarts.
 */
@Composable
fun EditGameDialog(
    controller: EglsController,
    game: ResourceStore.Game,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
) {
    val palette = Egls.palette
    var name by remember(game.id) { mutableStateOf(game.name) }
    var error by remember { mutableStateOf<String?>(null) }
    val cover = controller.covers.images[game.id]

    // Photo picker: no storage permission needed on any supported Android version.
    val pickCover = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        // The cover loader publishes the new bitmap through Compose state, so
        // the preview above updates without extra bookkeeping.
        if (uri != null) controller.setCover(game.id, uri)
    }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("编辑游戏", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 66.dp, height = 88.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.track),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    androidx.compose.foundation.Image(
                        bitmap = cover,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Txt("无封面", size = 11.sp, color = palette.dim)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                GlassButton(
                    label = "更换封面",
                    onClick = {
                        error = null
                        pickCover.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    },
                    backdrop = backdrop,
                    modifier = Modifier.fillMaxWidth(),
                    glyph = EglsGlyph.FOLDER,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        BasicTextField(
            value = name,
            onValueChange = { error = null; name = it.take(60) },
            singleLine = true,
            textStyle = TextStyle(color = palette.ink, fontSize = 15.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            decorationBox = { inner ->
                Box {
                    if (name.isEmpty()) Txt("名字", size = 14.sp, color = palette.dim.copy(alpha = 0.7f))
                    inner()
                }
            },
        )
        error?.let {
            Spacer(Modifier.height(6.dp))
            Txt(it, size = 12.sp, color = palette.danger, lineHeight = 17.sp)
        }

        Spacer(Modifier.height(16.dp))
        GlassButtonRow {
            GlassButton(
                label = "保存",
                onClick = {
                    val failure = controller.renameGame(game.id, name)
                    if (failure == null) onDismiss() else error = failure
                },
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
                accent = true,
            )
            GlassButton(
                label = "取消",
                onClick = onDismiss,
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 移出游戏 — confirms before deleting the library record of one entry. */
@Composable
fun RemoveGameDialog(
    controller: EglsController,
    game: ResourceStore.Game,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
) {
    val palette = Egls.palette
    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("移出游戏", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Txt(game.name, size = 13.sp, color = palette.dim, maxLines = 2)
        Spacer(Modifier.height(16.dp))
        GlassButtonRow {
            GlassButton(
                label = "移出",
                onClick = {
                    controller.removeGame(game.id)
                    onDismiss()
                },
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
            )
            GlassButton(
                label = "取消",
                onClick = onDismiss,
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
                accent = true,
            )
        }
    }
}

/**
 * 检查权限 — one row per storage volume, per game folder / SAF grant and per
 * app working directory, with a pass / fail marker. Re-run with 「重新检查」.
 */
@Composable
fun PermissionsDialog(controller: EglsController, backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    var rows by remember { mutableStateOf<List<PermissionRow>?>(null) }
    fun refresh() {
        rows = PermissionCheck.run(context, controller.games)
    }
    LaunchedEffect(Unit) { refresh() }
    val results = rows

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("检查权限", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (results == null) {
                Txt("检查中…", size = 13.sp, color = palette.dim)
            } else {
                results.forEach { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(
                            if (row.ok) "✓" else "✕",
                            size = 14.sp,
                            weight = FontWeight.Bold,
                            color = if (row.ok) palette.accent else palette.danger,
                        )
                        Spacer(Modifier.width(10.dp))
                        Txt(row.title, Modifier.weight(1f), size = 13.sp, maxLines = 2)
                        Txt(row.detail, size = 11.sp, color = palette.dim, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        GlassButtonRow {
            GlassButton(
                label = "重新检查",
                onClick = { refresh() },
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
            )
            GlassButton(
                label = "关闭",
                onClick = onDismiss,
                backdrop = backdrop,
                modifier = Modifier.weight(1f),
                accent = true,
            )
        }
    }
}

/**
 * 启动日志 — the text the native runtime wrote through `--log-file` during the
 * last launch (files/logs/last-run.log). This is where a failed start explains
 * itself, so no extra tool is needed.
 */
@Composable
fun StartupLogDialog(backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    val text = remember { readLogText(context) }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("启动日志", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            BasicText(
                text = text,
                style = TextStyle(
                    color = palette.ink.copy(alpha = 0.86f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace,
                ),
            )
        }
        Spacer(Modifier.height(14.dp))
        GlassButton(label = "关闭", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}

/** Reads the last-run log, keeping the tail when it is very long. */
internal fun readLogText(context: Context, maxLines: Int = 800): String {
    val file = EglsPrefs.logFile(context)
    if (!file.isFile) return "还没有启动日志。启动一次游戏后这里会显示引擎日志。"
    return try {
        val lines = file.readLines()
        val tail = if (lines.size > maxLines) lines.takeLast(maxLines) else lines
        val head = if (lines.size > maxLines) "… 共 ${lines.size} 行，显示最后 $maxLines 行\n" else ""
        head + tail.joinToString("\n")
    } catch (failure: Exception) {
        "读取日志失败：${failure.message ?: failure.javaClass.simpleName}"
    }
}


/** 更新提示：显示远端 update.json 的版本号与更新内容，可跳转下载页。 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("发现新版本 ${info.version}", size = 18.sp, weight = FontWeight.Bold, maxLines = 2)
        if (info.notes.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            info.notes.forEach { line ->
                Txt("· $line", size = 14.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(4.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        GlassButton(
            label = "前往下载",
            onClick = {
                UpdateChecker.openDownload(context, info)
                onDismiss()
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            accent = true,
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "稍后", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}


/** AliceSoft 运行时读取系统文件夹选择器加入的目录，需要「所有文件访问」才能不复制直接运行。 */
@Composable
fun AllFilesAccessDialog(backdrop: Backdrop, onDismiss: () -> Unit, onGrant: () -> Unit) {
    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("需要所有文件访问", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Txt(
            "AliceSoft 运行环境直接在游戏原目录运行，不复制游戏文件。" +
                "系统文件夹选择器加入的目录需要「所有文件访问」权限才能以原路径读取。",
            size = 14.sp, lineHeight = 20.sp,
        )
        Spacer(Modifier.height(16.dp))
        GlassButton(label = "去授权", onClick = onGrant, backdrop = backdrop, modifier = Modifier.fillMaxWidth(), accent = true)
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "取消", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}


/** 打开外部链接（用户群组 / 运行时仓库）；设备上没有浏览器时给出提示。 */
fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        runCatching {
            Toast.makeText(context, "无法打开链接：$url", Toast.LENGTH_LONG).show()
        }
    } catch (_: Exception) {
        runCatching {
            Toast.makeText(context, "无法打开链接：$url", Toast.LENGTH_LONG).show()
        }
    }
}

/** 打开用户群组（Telegram 链接）。 */
fun openGroup(context: Context) = openUrl(context, EglsPrefs.GROUP_URL)

/**
 * 免责声明（2026-12-24 重写）：只提供运行环境、不含游戏本体；版权归权利人；
 * 开源运行时遵循各自许可证；使用风险与存档备份由用户自行承担。
 */
@Composable
fun DisclaimerDialog(backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("免责声明", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .verticalScroll(rememberScrollState())
                .padding(14.dp)
        ) {
            Txt(
                "欢迎使用 AaIi。\n\n" +
                    "AaIi 只是一个运行环境：它在你的手机上模拟游戏原本需要的引擎，让你自己准备的游戏文件能够运行。它不包含、不提供、也不分发任何游戏本体、汉化补丁、图片、音乐或剧本等内容。\n\n" +
                    "一、关于游戏\n" +
                    "你运行的每一款游戏，其版权都属于各自的制作公司与权利人。请只运行你合法拥有的游戏，并支持正版。AaIi 与任何游戏厂商、发行商、汉化组均无关联，也未获得其授权或背书；游戏中出现的一切名称与商标归其权利人所有。\n\n" +
                    "二、关于引擎\n" +
                    "AaIi 集成了多个开源运行时（AliceSoft、YU-RIS、SystemNNN、Ethornell / BGI、CMVS 等），它们分别遵循各自的开源许可证，点击下方条目可前往对应仓库查看。EntisGLS 相关组件的权利归 Leshade Entis / Entis soft 所有，并适用其原使用许可。\n\n" +
                    "三、关于风险\n" +
                    "游戏文件、补丁与存档均由你自行准备和管理。因文件来源不明、版本不匹配、误操作或设备差异造成的无法启动、存档损坏、数据丢失等问题，需由你自行承担；重要存档请提前备份。开发者不对使用本应用造成的任何直接或间接损失负责。\n\n" +
                    "四、关于联系\n" +
                    "如权利人认为本应用侵犯了其合法权益，或你在使用中遇到问题，请通过下方用户群组联系我们，我们会及时处理。\n\n" +
                    "继续使用 AaIi，即表示你已阅读并同意以上内容。",
                size = 13.sp, lineHeight = 19.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Txt("开源运行时仓库（点击跳转）", size = 12.sp, weight = FontWeight.SemiBold, color = palette.dim)
        Spacer(Modifier.height(6.dp))
        EglsPrefs.RUNTIME_REPOS.forEach { repo ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { openUrl(context, repo.url) }
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(repo.label, Modifier.weight(1f), size = 13.sp, weight = FontWeight.Medium, color = palette.accent)
                Txt(repo.license, size = 11.sp, color = palette.dim, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Glyph(EglsGlyph.PLAY, palette.dim.copy(alpha = 0.55f), side = 11.dp)
            }
        }
        Spacer(Modifier.height(14.dp))
        GlassButton(
            label = "加入用户群组",
            onClick = { openGroup(context) },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "关闭", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}

/** WebDAV 存档同步设置：服务器地址 / 账号 / 密码 / 远程目录，可测试连接。 */
@Composable
fun WebDavDialog(backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    val initial = remember { SaveSync.loadConfig(context) }
    var url by remember { mutableStateOf(initial.url) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var remoteDir by remember { mutableStateOf(initial.remoteDir) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    @Composable
    fun field(label: String, value: String, hint: String, onChange: (String) -> Unit) {
        Txt(label, size = 12.sp, weight = FontWeight.SemiBold, color = palette.dim)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = palette.ink, fontSize = 14.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Txt(hint, size = 13.sp, color = palette.dim.copy(alpha = 0.7f), maxLines = 1)
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.height(12.dp))
    }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("WebDAV 存档同步", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Txt(
            "存档会以 zip 上传到远程目录，文件名是游戏名。密码只存在本机。",
            size = 12.sp, color = palette.dim, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(14.dp))
        field("服务器地址", url, "https://dav.example.com") { url = it }
        field("账号", username, "用户名") { username = it }
        field("密码", password, "密码或应用专用密码") { password = it }
        field("远程目录", remoteDir, "/AaIi/saves") { remoteDir = it }
        status?.let {
            Txt(it, size = 13.sp, color = palette.accent, lineHeight = 18.sp)
            Spacer(Modifier.height(12.dp))
        }
        GlassButton(
            label = if (testing) "测试中…" else "测试连接",
            onClick = {
                if (testing) return@GlassButton
                testing = true
                status = null
                val config = SaveSync.WebDavConfig(url, username, password, remoteDir)
                scope.launch {
                    status = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            SaveSync.testConnection(config)
                        }
                    } catch (error: Exception) {
                        "连接失败：${error.message ?: error.javaClass.simpleName}"
                    }
                    testing = false
                }
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            enabled = url.isNotBlank() && !testing,
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(
            label = "保存",
            onClick = {
                SaveSync.saveConfig(
                    context,
                    SaveSync.WebDavConfig(url, username, password, remoteDir),
                )
                onDismiss()
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            accent = true,
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "取消", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}

/** AI 供应商配置弹窗：OpenAI 兼容接口地址 / 密钥 / 模型，密钥只存本机。 */
@Composable
fun AiTranslateDialog(backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    val initial = remember { AiTranslate.readConfig(context) }
    var endpoint by remember { mutableStateOf(initial.endpoint) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.model) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    @Composable
    fun field(label: String, value: String, hint: String, onChange: (String) -> Unit) {
        Txt(label, size = 12.sp, weight = FontWeight.SemiBold, color = palette.dim)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = palette.ink, fontSize = 14.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.track)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Txt(hint, size = 13.sp, color = palette.dim.copy(alpha = 0.7f), maxLines = 1)
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.height(12.dp))
    }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Txt("AI 供应商", size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Txt(
            "自备 OpenAI 兼容接口，游戏文本批量翻译成简体中文并缓存。密钥只存在本机。",
            size = 12.sp, color = palette.dim, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(14.dp))
        field("接口地址", endpoint, "https://api.openai.com/v1") { endpoint = it }
        field("密钥", apiKey, "sk-...") { apiKey = it }
        field("模型", model, "模型名") { model = it }
        status?.let {
            Txt(it, size = 13.sp, color = palette.accent, lineHeight = 18.sp)
            Spacer(Modifier.height(12.dp))
        }
        GlassButton(
            label = if (testing) "测试中…" else "测试",
            onClick = {
                if (testing) return@GlassButton
                testing = true
                status = null
                AiTranslate.writeConfig(context, AiTranslate.Config(endpoint, apiKey, model))
                scope.launch {
                    status = try {
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            AiTranslate.translate(context, listOf("こんにちは、世界。"))
                        }
                        "测试成功：${result.firstOrNull().orEmpty()}"
                    } catch (error: Exception) {
                        "测试失败：${error.message ?: error.javaClass.simpleName}"
                    }
                    testing = false
                }
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            enabled = endpoint.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() && !testing,
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(
            label = "保存",
            onClick = {
                AiTranslate.writeConfig(context, AiTranslate.Config(endpoint, apiKey, model))
                onDismiss()
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth(),
            accent = true,
        )
        Spacer(Modifier.height(10.dp))
        GlassButton(label = "取消", onClick = onDismiss, backdrop = backdrop, modifier = Modifier.fillMaxWidth())
    }
}
