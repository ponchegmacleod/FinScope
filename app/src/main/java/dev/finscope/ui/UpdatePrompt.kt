package dev.finscope.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.finscope.data.AppUpdates

@Composable fun UpdatePrompt(updates: AppUpdates) {
    val context=LocalContext.current
    val current by updates.state.collectAsStateWithLifecycle()
    var active by remember { mutableStateOf(false) }
    LifecycleResumeEffect(updates) {
        active=true
        updates.checkForUpdate()
        onPauseOrDispose { active=false }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if(context.packageManager.canRequestPackageInstalls()) updates.download()
        else updates.failed("Для обновления разрешите установку из FinScope в настройках Android.")
    }
    val status=current ?: return
    val info=status.release
    val progress=status.progress
    LaunchedEffect(active,status.ready) {
        val file=status.ready ?: return@LaunchedEffect
        if(!active) return@LaunchedEffect
        try {
            val uri=FileProvider.getUriForFile(context,context.packageName+".updates",file)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            updates.close()
        } catch(_: Exception) { updates.failed("Не удалось открыть установщик Android. Проверьте разрешение на установку.") }
    }
    AlertDialog(
        onDismissRequest={ if(progress==null) updates.close() },
        title={ Text(if(info==null) "Обновления" else "Доступна версия ${info.version}") },
        text={
            Text(when {
                status.message.isNotBlank() -> status.message
                progress==100 || status.ready!=null -> "Проверяем файл и подпись…"
                progress!=null -> "Загружаем обновление · $progress %"
                else -> "Скачать обновление с GitHub (около ${(info!!.size+999999)/1000000} МБ)? Android попросит подтвердить установку. Счета и операции сохранятся."
            })
        },
        confirmButton={
            if(info!=null && progress==null && status.ready==null) TextButton(onClick={
                try {
                    if(context.packageManager.canRequestPackageInstalls()) updates.download()
                    else permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${context.packageName}")))
                } catch(_: Exception) { updates.failed("Откройте настройки Android и разрешите установку из FinScope.") }
            }) { Text("Обновить") }
            else if(info==null || progress!=null) TextButton(onClick=updates::close) {
                Text(if(status.checking || progress!=null)"Отмена" else "Закрыть")
            }
        },
        dismissButton={ if(info!=null && progress==null) TextButton(onClick=updates::close) { Text("Позже") } }
    )
}
