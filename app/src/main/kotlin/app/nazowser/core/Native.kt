package app.nazowser.core

object Native {
    init { System.loadLibrary("nazocore") }
    external fun version(): String
}
