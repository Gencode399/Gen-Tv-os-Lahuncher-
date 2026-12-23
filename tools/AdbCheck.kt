package tv.gen.os.setup
fun main(a: Array<String>) {
    var asked = false
    Adb.connect(Adb.newKey(), "check", a[0].toInt()) { asked = true }.use {
        val x = it.shell("echo hello"); val y = it.shell("nope")
        check(asked && x.text == "hello" && x.code == 0 && y.text == "no such thing" && y.code == 1) { "${x.text} ${x.code} ${y.text} ${y.code}" }
    }
}
