package dev.finscope.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.finscope.core.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

private val Context.preferences by preferencesDataStore("device")
private val HAS_PIN=booleanPreferencesKey("pin")
private val BIOMETRIC=booleanPreferencesKey("bio")
private val BLOCK=booleanPreferencesKey("screens")
private val LOCK=intPreferencesKey("timeout")
private val PACKAGES=stringSetPreferencesKey("banks")
private val MODE=stringPreferencesKey("dataset")
private val PENALTY=longPreferencesKey("nextTry")
private val COUNT=intPreferencesKey("fail")
private val REPORTS=stringSetPreferencesKey("delivered")
private val RATE_SYNC=booleanPreferencesKey("rates")
private val DEFAULTS=booleanPreferencesKey("setup")

data class DeviceSettings(val pin: Boolean=false,val bio: Boolean=false,val block: Boolean=false,val delay: Int=60,
    val packages: Set<String> = emptySet(),val dataset: String="personal",val pauseUntil: Long=0,
    val autoRates: Boolean=true,val setup: Boolean=false)
private fun Preferences.convert()=DeviceSettings(this[HAS_PIN] ?: false,this[BIOMETRIC] ?: false,this[BLOCK] ?: false,
    this[LOCK] ?: 60,this[PACKAGES].orEmpty().filterTo(hashSetOf()) { it in knownBankApps },
    this[MODE] ?: "personal",this[PENALTY] ?: 0L,this[RATE_SYNC] ?: true,this[DEFAULTS] ?: false)

@Singleton class Vault @Inject constructor(@ApplicationContext private val context: Context) {
    private val random=SecureRandom()
    private val alias="finscope.storage.v1"
    private val folder=File(context.noBackupFilesDir,"vault").apply { mkdirs() }
    private val store=context.preferences
    private val attempts=Mutex()
    val settings=store.data.map { it.convert() }.distinctUntilChanged()
    suspend fun initial()=settings.first()
    suspend fun choose(name: String) { store.edit { it[MODE]=name } }
    suspend fun setup() { store.edit { it[DEFAULTS]=true } }
    suspend fun rates(enabled: Boolean) { store.edit { it[RATE_SYNC]=enabled } }
    suspend fun protection(block: Boolean,delay: Int,bio: Boolean) {
        store.edit { it[BLOCK]=block; it[LOCK]=delay.coerceIn(0,86400); it[BIOMETRIC]=bio && it[HAS_PIN]==true }
    }
    suspend fun selectApps(packages: Set<String>) {
        store.edit { it[PACKAGES]=packages.intersect(knownBankApps.keys) }
    }
    suspend fun delivered() = store.data.first()[REPORTS].orEmpty()
    suspend fun mark(delivered: Set<String>) {
        store.edit { it[REPORTS]=delivered.sortedDescending().take(500).toSet() }
    }
    private fun keyStore()=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    @Synchronized private fun key(): SecretKey {
        val existing=keyStore().getKey(alias,null) as? SecretKey
        if(existing!=null) return existing
        val g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    private fun file(name: String): AtomicFile {
        require(name.matches(Regex("[a-zA-Z0-9._-]{1,120}")))
        return AtomicFile(File(folder,name))
    }
    fun has(name: String)=file(name).baseFile.exists()
    fun remove(name: String)=file(name).delete()
    @Synchronized fun write(name: String,payload: ByteArray) {
        val contentKey=ByteArray(32).also(random::nextBytes)
        try {
            val wrapper=Cipher.getInstance("AES/GCM/NoPadding")
            wrapper.init(Cipher.ENCRYPT_MODE,key())
            wrapper.updateAAD(name.toByteArray())
            val wrapped=wrapper.doFinal(contentKey)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(contentKey,"AES"))
            cipher.updateAAD(name.toByteArray())
            require(wrapper.iv.size==12 && cipher.iv.size==12 && wrapped.size==48)
            val encrypted=cipher.doFinal(payload)
            val f=file(name)
            folder.mkdirs()
            val out=f.startWrite()
            try {
                out.write(wrapper.iv)
                out.write(wrapped)
                out.write(cipher.iv)
                out.write(encrypted)
                f.finishWrite(out)
            } catch (e: Throwable) {
                f.failWrite(out)
                throw e
            }
        } finally { contentKey.fill(0) }
    }
    @Synchronized fun read(name: String): ByteArray {
        val data=file(name).readFully()
        require(data.size>=88)
        val wrapper=Cipher.getInstance("AES/GCM/NoPadding")
        wrapper.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        wrapper.updateAAD(name.toByteArray())
        val contentKey=wrapper.doFinal(data,12,48)
        try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(contentKey,"AES"),GCMParameterSpec(128,data,60,12))
            cipher.updateAAD(name.toByteArray())
            return cipher.doFinal(data,72,data.size-72)
        } finally { contentKey.fill(0) }
    }
    @Synchronized fun databaseKey(name: String): ByteArray {
        val slot="db-$name"
        if (!has(slot)) {
            check(!context.getDatabasePath("$name.db").exists())
            val bytes=ByteArray(32).also(random::nextBytes)
            try { write(slot,bytes) } finally { bytes.fill(0) }
        }
        return read(slot)
    }
    suspend fun verify(pin: CharArray): Boolean = attempts.withLock {
        try {
            val prefs=store.data.first()
            if (prefs[HAS_PIN]!=true) return@withLock true
            if (System.currentTimeMillis()<(prefs[PENALTY] ?: 0)) return@withLock false
            val expected=read("app.pin")
            val derived=SecureArchive.derive(pin,expected.copyOfRange(0,16),210000)
            val yes=MessageDigest.isEqual(expected.copyOfRange(16,expected.size),derived)
            expected.fill(0)
            derived.fill(0)
            store.edit {
                val n=if (yes) 0 else (it[COUNT] ?: 0)+1
                it[COUNT]=n
                it[PENALTY]=if (n<5) 0L else System.currentTimeMillis()+30_000L*(1L shl (n-5).coerceAtMost(5))
            }
            yes
        } finally { pin.fill('\u0000') }
    }
    suspend fun setPin(pin: CharArray?) = attempts.withLock {
        if (pin!=null) try {
            require(pin.size in 6..12 && pin.all { it in '0'..'9' })
            val salt=ByteArray(16).also(random::nextBytes)
            val derived=SecureArchive.derive(pin,salt,210000)
            try { write("app.pin",salt+derived) } finally { derived.fill(0) }
        } finally { pin.fill('\u0000') }
        store.edit {
            it[HAS_PIN]=pin!=null
            it[PENALTY]=0L
            it[COUNT]=0
            if (pin==null) it[BIOMETRIC]=false
        }
        if(pin==null) remove("app.pin")
    }
    suspend fun wipe() {
        store.edit { it.clear() }
        keyStore().deleteEntry(alias)
        folder.listFiles().orEmpty().forEach { it.delete() }
    }
}
