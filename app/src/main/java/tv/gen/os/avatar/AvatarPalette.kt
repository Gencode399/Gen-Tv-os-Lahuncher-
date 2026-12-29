package tv.gen.os.avatar

/** Original Gen avatar palette; no platform avatar assets are used. */
object AvatarPalette {
    val SKIN = intArrayOf(
        0xffffe2c4.toInt(), 0xfff2c49b.toInt(), 0xffd99a6c.toInt(),
        0xffb97745.toInt(), 0xff8a5134.toInt(), 0xff4f2d22.toInt(),
    )
    val HAIR_COLOR = intArrayOf(
        0xff17151a.toInt(), 0xff4a2c20.toInt(), 0xff9a4f28.toInt(), 0xffd5a43a.toInt(), 0xffc7ccd6.toInt(),
    )
    val EYE = intArrayOf(
        0xff5a3524.toInt(), 0xff3c78a8.toInt(), 0xff3f7d5a.toInt(), 0xff9a7438.toInt(),
    )
    val OUTFIT = intArrayOf(
        0xff247f92.toInt(), 0xffd66b55.toInt(), 0xff7565b8.toInt(), 0xff3f7d58.toInt(), 0xff343a46.toInt(),
    )
    val BACKGROUND = intArrayOf(
        0xff17354a.toInt(), 0xff2c2345.toInt(), 0xff174a43.toInt(), 0xff512b3c.toInt(), 0xff20242c.toInt(),
    )

    fun rgb(color: Int) = floatArrayOf(
        ((color ushr 16) and 255) / 255f,
        ((color ushr 8) and 255) / 255f,
        (color and 255) / 255f,
    )
}
