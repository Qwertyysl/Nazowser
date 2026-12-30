package app.nazowser

import app.nazowser.ui.asAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {
    @Test fun addresses() {
        for ((typed, url) in listOf(
            "youtube.com" to "https://youtube.com", " m.youtube.com/watch?v=1 " to "https://m.youtube.com/watch?v=1",
            "http://a.my" to "http://a.my", "192.168.1.1" to "http://192.168.1.1", "192.168.1.1:8080/x" to "http://192.168.1.1:8080/x",
            "localhost:3000" to "http://localhost:3000", "1337x.to" to "https://1337x.to", "bola.com.my" to "https://bola.com.my",
        )) assertEquals(url, asAddress(typed))
    }
    @Test fun searches() {
        for (typed in listOf("", "resepi nasi lemak", "3.14", "apa itu dns?", "harga iphone 17", "nazowser", "v1.2 baru")) assertNull(typed, asAddress(typed))
    }
}
