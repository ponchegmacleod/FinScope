package dev.finscope.core

fun Int.countText(one: String,few: String,many: String): String {
    val n=kotlin.math.abs(toLong())
    val word=if(n%100 in 11..14) many else when((n%10).toInt()) {
        1 -> one
        in 2..4 -> few
        else -> many
    }
    return "$this $word"
}
fun Int.operationsText()=countText("операция","операции","операций")
fun Int.rowsText()=countText("строка","строки","строк")
