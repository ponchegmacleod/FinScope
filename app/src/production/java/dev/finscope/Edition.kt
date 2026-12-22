package dev.finscope

import dev.finscope.core.Ledger
import dev.finscope.data.Vault

object Edition {
    const val lab=false
    val extension: dev.finscope.ui.Extensions?=null
    fun initial(today: Long)= Ledger()
    fun remember(vault: Vault,ledger: Ledger) = Unit
}
