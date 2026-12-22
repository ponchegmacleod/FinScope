package dev.finscope

import dev.finscope.core.*
import dev.finscope.data.Vault
import dev.finscope.labkit.*

object Edition {
    const val lab=true
    val extension: dev.finscope.ui.Extensions?=dev.finscope.ui.LabTools
    fun initial(today: Long)=Generator.generate(Scenario.OWNER.config(today))
    fun remember(vault: Vault,ledger: Ledger) {
        vault.write("lab.previous",ledger.packed())
    }
}
