package ink.tooru.bicobico.data

// Bilibili /x/emote/package?business=reply&ids=1,2,3. Only fetch images that are displayed.
internal fun readBulletEmotes(lines: Sequence<String>): Map<String,String> = lines.associate {
    it.substringBefore('\t') to "https://i0.hdslb.com/bfs/emote/${it.substringAfter('\t')}.png"
}

private val bracketEmote = Regex("""\[[^\[\]\r\n]+]""")

internal fun bulletEmotes(text: String, catalog: Map<String,String>,
                          supplied: Map<String,String> = emptyMap()): Map<String,String> {
    if ('[' !in text) return supplied
    return buildMap {
        bracketEmote.findAll(text).forEach { match ->
            catalog[match.value]?.let { put(match.value,it) }
        }
        putAll(supplied)
    }
}

/** Wire types used by DmSegMobileReply and DanmakuElem. Unknown fields are skipped. */
internal class Wire(private val bytes: ByteArray, var offset: Int = 0, val limit: Int = bytes.size) {
    fun number(): Long {
        var value = 0L
        for (shift in 0..63 step 7) {
            require(offset < limit)
            val next = bytes[offset++].toInt()
            if (shift == 63) require(next in 0..1)
            value = value or ((next and 127).toLong() shl shift)
            if (next >= 0) return value
        }
        error("Invalid varint")
    }
    private fun advance(length: Long): Int {
        require(length in 0..(limit - offset).toLong())
        offset += length.toInt()
        return offset
    }
    fun message(): Wire {
        val length = number()
        return Wire(bytes,offset,advance(length))
    }
    fun text() = bytes.decodeToString(offset,limit)
    fun skip(tag: Int) {
        require(tag ushr 3 != 0)
        when (tag and 7) {
            0 -> number()
            1 -> advance(8)
            2 -> advance(number())
            5 -> advance(4)
            else -> error("Invalid wire type")
        }
    }
}

// VIP gradients decorate the outline. The foreground remains the message/user colour.
data class BulletInk(val rgb: Int? = null, val gradient: Boolean = false)
internal fun bulletInk(color: Any?, colorful: Any?) = BulletInk(
    color?.toString()?.toIntOrNull()?.takeIf { it in 0..0xffffff },
    colorful?.toString()?.toIntOrNull() == 60001
)

internal data class Segment(val rows: List<Bullet>, val raw: Int = rows.size, val state: Int = 0,
                            val web: Boolean = false, val verified: Boolean = false)

internal fun decodeSegment(bytes: ByteArray) = segmentReply(bytes).rows

internal fun segmentReply(bytes: ByteArray): Segment {
    var raw = 0
    var state = 0
    val stream = Wire(bytes)
    val result = mutableListOf<Bullet>()
    while (stream.offset < stream.limit) {
        val tag = stream.number().toInt()
        if (tag == 16) { state = stream.number().toInt(); continue }
        require(tag ushr 3 !in 1..2 || tag == 10)
        if (tag != 10) { stream.skip(tag); continue }
        raw++
        val elem = stream.message()
        var color: Long? = null
        var colorful = 0L
        var time = 0L
        var text = ""
        var mode = 1
        while (elem.offset < elem.limit) {
            when (val field = elem.number().toInt()) {
                16 -> time = elem.number()
                24 -> mode = elem.number().toInt()
                40 -> color = elem.number()
                192 -> colorful = elem.number()
                58 -> text = elem.message().text()
                else -> elem.skip(field)
            }
        }
        if (time >= 0 && text.isNotBlank() && mode in 1..6) result += Bullet(time,text,ink = bulletInk(color,colorful))
    }
    return Segment(result.sortedBy { it.ms },raw,state)
}

internal const val BULLET_SEGMENT_MS = 360000L
internal fun bulletSegment(ms: Long) = ms.coerceAtLeast(0L) / BULLET_SEGMENT_MS + 1
internal fun bulletSegmentCount(durationMs: Long) = bulletSegment(durationMs.coerceAtLeast(1L) - 1)

// Preserve real, identical messages from different people. Stable keys also keep the
// reader's viewport in place when an earlier segment is inserted above the current one.
internal fun mergeBullets(existing: List<Bullet>, segment: Long, items: List<Bullet>): List<Bullet> {
    if (items.isEmpty()) return existing
    val incoming = items.mapIndexed { i,b -> b.copy(rowKey = (segment shl 32) + i) }
    if (existing.isEmpty() || existing.last().ms <= incoming.first().ms) return existing + incoming
    if (incoming.last().ms <= existing.first().ms) return incoming + existing
    return (existing + incoming).sortedBy { it.ms }
}
