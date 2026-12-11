package cz.vymak.lampyris.data.api

/** Loads synthetic JSON fixtures from app/src/test/resources/fixtures (invented data, Firefly III v6.7.15 shapes). */
object Fixtures {
    fun read(name: String): String {
        val stream = Fixtures::class.java.getResourceAsStream("/fixtures/$name")
            ?: error("Missing test fixture: fixtures/$name")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
