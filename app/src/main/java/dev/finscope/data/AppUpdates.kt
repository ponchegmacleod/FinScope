package dev.finscope.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.FileProvider
import dev.finscope.BuildConfig
import dev.finscope.core.*
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl

class UpdateFiles: FileProvider()

data class UpdateState(val release: ReleaseInfo?=null,val message: String="",val progress: Int?=null,
                       val ready: File?=null,val checking: Boolean=false)

class AppUpdates(private val app: Context,private val scope: CoroutineScope) {
    private val _state=MutableStateFlow<UpdateState?>(null)
    val state=_state.asStateFlow()
    private var last: Long?=null
    private var task: Job?=null
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS).readTimeout(25,TimeUnit.SECONDS)
            .callTimeout(5,TimeUnit.MINUTES).followRedirects(false).followSslRedirects(false).build()
    }
    private val folder get()=File(app.cacheDir,"updates")
    private val hosts=setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com",
        "github-releases.githubusercontent.com")
    private fun <T> read(url: String,block: (InputStream)->T): T {
        var next=url.toHttpUrl()
        repeat(6) {
            require(next.isHttps && next.host in hosts && next.port==443 && next.username.isEmpty() && next.password.isEmpty())
            val request=Request.Builder().url(next).header("Cache-Control","no-cache").build()
            client.newCall(request).execute().use { r ->
                if(r.code==200) return r.body.byteStream().use(block)
                require(r.isRedirect)
                next=requireNotNull(next.resolve(requireNotNull(r.header("Location"))))
            }
        }
        error("Too many redirects")
    }

    fun checkForUpdate(manual: Boolean=false) {
        if(BuildConfig.DEBUG || task?.isActive==true || _state.value!=null) return
        val now=SystemClock.elapsedRealtime()
        if(!manual && last?.let { now-it<60_000L }==true) return
        last=now
        if(manual) _state.value=UpdateState(message="Ищем новую версию на GitHub…",checking=true)
        task=scope.launch {
            try {
                val release=withContext(Dispatchers.IO) {
                    folder.listFiles()?.filter { it.name.startsWith("pending-") || it.name=="build-${BuildConfig.VERSION_CODE}.apk" }
                        ?.forEach { it.delete() }
                    read(UPDATE_INDEX) { ReleaseInfo.read(it.bounded(16384).decodeToString(),app.packageName,BuildConfig.VERSION_CODE.toLong()) }
                }
                _state.value=when {
                    release!=null -> UpdateState(release)
                    manual -> UpdateState(message="Установлена последняя версия.")
                    else -> null
                }
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) { _state.value=if(manual) UpdateState(message="GitHub недоступен. Проверьте подключение и повторите позже.") else null }
        }
    }
    fun close() {
        task?.cancel()
        _state.value=null
    }
    fun failed(message: String) { _state.value=UpdateState(_state.value?.release,message) }

    fun download() {
        val info=_state.value?.release ?: return
        if(task?.isActive==true) return
        _state.value=UpdateState(info,progress=0)
        task=scope.launch {
            try {
                val file=withContext(Dispatchers.IO) {
                    val ctx=currentCoroutineContext()
                    folder.mkdirs()
                    val tmp=File.createTempFile("pending-",".apk",folder)
                    try {
                        var count=0L
                        val digest=MessageDigest.getInstance("SHA-256")
                        read(info.url) { source ->
                            tmp.outputStream().use { target ->
                                val buf=ByteArray(65536)
                                var prev=0
                                while(true) {
                                    ctx.ensureActive()
                                    val n=source.read(buf)
                                    if(n<0) break
                                    count+=n
                                    require(count<=info.size)
                                    digest.update(buf,0,n)
                                    target.write(buf,0,n)
                                    val percent=(count*100/info.size).toInt()
                                    if(prev!=percent) {
                                        prev=percent
                                        _state.update { if(it?.release==info && it.progress!=null) it.copy(progress=percent) else it }
                                    }
                                }
                            }
                        }
                        require(count==info.size && digest.digest().toHexString()==info.sha256)
                        verify(tmp,info)
                        ctx.ensureActive()
                        val dest=File(folder,"build-${info.code}.apk")
                        require(tmp.renameTo(dest))
                        dest
                    } finally { tmp.delete() }
                }
                _state.value=UpdateState(info,ready=file)
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) {
                if(isActive) failed("Не удалось загрузить или проверить обновление. Текущая версия сохранена.")
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun verify(file: File,info: ReleaseInfo) {
        val pm=app.packageManager
        val flags=PackageManager.GET_SIGNING_CERTIFICATES
        val mine=pm.getPackageInfo(app.packageName,flags)
        val apk=requireNotNull(pm.getPackageArchiveInfo(file.absolutePath,flags))
        require(apk.packageName==app.packageName && apk.longVersionCode==info.code && info.code>mine.longVersionCode)
        val trusted=requireNotNull(mine.signingInfo).apkContentsSigners.toSet()
        require(trusted.isNotEmpty() && trusted==requireNotNull(apk.signingInfo).apkContentsSigners.toSet())
    }
}
