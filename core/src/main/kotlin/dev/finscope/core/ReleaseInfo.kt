package dev.finscope.core

import kotlinx.serialization.json.*

const val RELEASES="https://github.com/ponchegmacleod/FinScope/releases"
const val UPDATE_INDEX="$RELEASES/latest/download/update.json"
data class ReleaseInfo(val version: String,val code: Long,val file: String,val size: Long,val sha256: String) {
    val url get()="$RELEASES/download/v$version/$file"
    companion object {
        fun read(text: String,appId: String,installed: Long): ReleaseInfo? {
            val name=when(appId) {
                "dev.finscope" -> "FinScope.apk"
                "dev.finscope.lab" -> "FinScope-Lab.apk"
                else -> return null
            }
            val root=json.parseToJsonElement(text).jsonObject
            val code=root.getValue("versionCode").jsonPrimitive.long
            if(code<=installed) return null
            val version=root.getValue("version").jsonPrimitive.content
            require(version.matches(Regex("""[0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6}""")))
            val item=root.getValue("files").jsonObject.getValue(name).jsonObject
            val size=item.getValue("size").jsonPrimitive.long
            val hash=item.getValue("sha256").jsonPrimitive.content.lowercase()
            require(size in 1L..(160L shl 20) && hash.matches(Regex("[a-f0-9]{64}")))
            return ReleaseInfo(version,code,name,size,hash)
        }
    }
}
