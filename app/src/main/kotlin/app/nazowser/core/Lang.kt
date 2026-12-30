package app.nazowser.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Language(val label: String) { ENGLISH("English"), MALAY("Bahasa Melayu") }

/** What the app speaks. Screens showing a text from [tr] follow a change at once. */
var language by mutableStateOf(Language.ENGLISH)

fun tr(english: String, malay: String) = if (language == Language.MALAY) malay else english
/** English adds an "s" where Malay does not. */
fun count(n: Int, one: String, malay: String, many: String = one + "s") = "$n " + tr(if (n == 1) one else many, malay)
