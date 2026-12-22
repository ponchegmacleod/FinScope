package dev.finscope.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.finscope.core.*
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class SourceFile(val title: String,val bytes: ByteArray)
data class FileDraft(val input: SourceFile,val parsed: ParsedFile?=null,val account: String?=null,
    val problem: String="",val separator: Char?=null,val selected: Boolean=true)
data class Batch(val dataset: String,val files: List<FileDraft>)

@Singleton class Documents @Inject constructor(
    @ApplicationContext private val context: Context,val pdf: AndroidPdf
) {
    private val resolver=context.contentResolver
    fun content(uri: Uri,limit: Int=ARCHIVE_LIMIT): ByteArray {
        ensure(uri.scheme=="content","Выберите файл через системное меню")
        return resolver.openInputStream(uri)?.use { it.bounded(limit) } ?: throw UserMessage("Не удалось открыть выбранный файл")
    }
    fun write(uri: Uri,block: (OutputStream)->Unit) {
        ensure(uri.scheme=="content","Выберите место сохранения")
        val out=resolver.openOutputStream(uri,"wt") ?: throw UserMessage("Не удалось открыть файл для записи")
        out.use(block)
    }
    fun read(uris: List<Uri>,b: Book): Batch {
        ensure(uris.isNotEmpty() && uris.size<=64,"Выберите от 1 до 64 выписок")
        var remaining=36*1024*1024
        val files=uris.distinct().mapIndexed { i,uri ->
            var name="Файл ${i+1}"
            try {
                ensure(uri.scheme=="content","Недоступный адрес файла")
                resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
                    if(cursor.moveToFirst()) name=clean(cursor.getString(0).orEmpty().ifBlank { name },140)
                }
                val bytes=content(uri,minOf(MAX_FILE_SIZE,remaining))
                remaining-=bytes.size
                parse(b,SourceFile(name,bytes))
            } catch(_: Exception) {
                FileDraft(SourceFile(name,byteArrayOf()),problem="Ошибка доступа или превышен лимит 24 МБ на файл, 36 МБ на сеанс",selected=false)
            }
        }
        return Batch(b.dataset,files)
    }
    fun parse(b: Book,file: SourceFile,accountId: String?=null,mapping: Map<Field,Int>?=null,sep: Char?=null,
              existing: FileTable?=null): FileDraft {
        return try {
            val table=existing ?: StatementFiles.read(file.title,file.bytes,pdf,sep)
            val state=b.data
            val cols=mapping ?: table.mapping(state)
            val code=table.accountCode ?: cols[Field.CURRENCY]?.let { column ->
                table.rows.take(50).mapNotNull { it.getOrNull(column)?.let(::currencyCode) }.distinct().singleOrNull()
            }
            val candidates=state.accounts.filter { a ->
                (table.bank==null || a.bankId==table.bank) && (code==null || code==a.currency)
            }
            val selected=accountId?.let(state::account) ?: candidates.singleOrNull()
            val account=selected ?: Account(bankId=table.bank ?: PKO,name="Просмотр",currency=code ?: state.currency())
            val parsed=StatementImporter(state).parse(table,account,mapping ?: table.mapping(state,account.bankId))
            FileDraft(file,parsed,selected?.id,separator=table.separator ?: sep)
        } catch(e: Exception) {
            val text=e.message.orEmpty()
            val reason=if (text.length in 2..135 && text.first() in 'А'..'Я' && text.none { it.isISOControl() }) clean(text,135)
                else "Неподдерживаемый, защищённый или повреждённый документ"
            FileDraft(file,problem=reason,separator=sep,selected=false)
        }
    }
}
