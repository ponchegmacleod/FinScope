package dev.finscope

import dev.finscope.core.*
import dev.finscope.data.*
import dev.finscope.labkit.*
import kotlinx.serialization.Serializable

@Serializable data class LabFile(val id: String=uid(),val name: String,val count: Int,val day: Long,val snapshot: Boolean=false)
@Serializable data class Shelf(val selected: String="start",val files: List<LabFile> = emptyList())

class LabShelf(private val vault: Vault) {
    fun list(current: Book): Shelf {
        val shelf=if(vault.has("lab.catalog")) json.decodeFromString<Shelf>(vault.read("lab.catalog").decodeToString())
            else Shelf(files=listOf(LabFile("start","Основной набор",current.data.transactions.size,current.today)))
        return shelf.copy(files=shelf.files.map { if(it.id==shelf.selected) it.copy(count=current.data.transactions.size,day=current.today) else it })
    }
    private fun save(shelf: Shelf)=vault.write("lab.catalog",json.encodeToString(shelf).toByteArray())
    private fun slot(id: String)="set-$id"
    fun config(b: Book): GenConfig {
        val name="gen-"+list(b).selected
        return if(vault.has(name)) json.decodeFromString<GenConfig>(vault.read(name).decodeToString())
        else Scenario.OWNER.config(b.today,b.data.settings.labSeed)
    }
    fun storeConfig(b: Book,c: GenConfig)=vault.write("gen-"+list(b).selected,json.encodeToString(c).toByteArray())
    fun make(b: Book,title: String,snapshot: Boolean) {
        val catalog=list(b)
        val name=clean(title,64)
        ensure(name.isNotBlank() && catalog.files.none { it.name.equals(name,true) },"Укажите новое имя")
        val item=LabFile(name=name,count=b.data.transactions.size,day=b.today,snapshot=snapshot)
        vault.write(slot(item.id),b.data.packed())
        if (!snapshot) vault.write("gen-"+item.id,json.encodeToString(config(b)).toByteArray())
        save(catalog.copy(files=catalog.files+item))
    }
    suspend fun activate(repo: Journal,item: LabFile) {
        val b=repo.current
        val catalog=list(b)
        ensure(catalog.selected!=item.id,"Это текущий набор")
        val next=unpack(vault.read(slot(item.id)).inputStream())
        if (!item.snapshot) vault.write(slot(catalog.selected),b.data.packed())
        repo.replace(next,checkpoint=item.snapshot)
        if (!item.snapshot) {
            save(catalog.copy(selected=item.id))
            vault.remove("lab.previous")
        }
    }
    fun remove(b: Book,item: LabFile) {
        val catalog=list(b)
        ensure(catalog.selected!=item.id,"Переключитесь на другой набор перед удалением")
        save(catalog.copy(files=catalog.files.filterNot { it.id==item.id }))
        vault.remove(slot(item.id))
        vault.remove("gen-"+item.id)
    }
}
