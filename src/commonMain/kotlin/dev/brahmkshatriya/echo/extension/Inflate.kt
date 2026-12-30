package dev.brahmkshatriya.echo.extension

/** Minimal zlib (RFC 1950/1951) decompressor, as Kotlin/Wasm has no java.util.zip. */
internal fun inflateZlib(data: ByteArray): ByteArray {
    require(data.size > 2 && data[0].toInt() and 0x0F == 8) { "Not a zlib stream" }
    return Inflater(data, start = 2).inflate()
}

private class Huffman(lengths: IntArray) {
    val counts = IntArray(16)
    val symbols = IntArray(lengths.size)

    init {
        lengths.forEach { counts[it]++ }
        counts[0] = 0
        val offsets = IntArray(16)
        for (i in 1 until 16) offsets[i] = offsets[i - 1] + counts[i - 1]
        lengths.forEachIndexed { symbol, length ->
            if (length > 0) symbols[offsets[length]++] = symbol
        }
    }
}

private class Inflater(private val input: ByteArray, start: Int) {
    private var position = start
    private var bitBuffer = 0
    private var bitCount = 0
    private var output = ByteArray(8192)
    private var size = 0

    fun inflate(): ByteArray {
        do {
            val last = bits(1) == 1
            when (bits(2)) {
                0 -> stored()
                1 -> codes(FIXED_LITERALS, FIXED_DISTANCES)
                2 -> dynamic()
                else -> error("Invalid block type")
            }
        } while (!last)
        return output.copyOf(size)
    }

    private fun bits(need: Int): Int {
        while (bitCount < need) {
            bitBuffer = bitBuffer or ((input[position++].toInt() and 0xFF) shl bitCount)
            bitCount += 8
        }
        val value = bitBuffer and ((1 shl need) - 1)
        bitBuffer = bitBuffer ushr need
        bitCount -= need
        return value
    }

    private fun write(byte: Byte) {
        if (size == output.size) {
            check(size < MAX_OUTPUT) { "Lyrics payload too large" }
            output = output.copyOf(size * 2)
        }
        output[size++] = byte
    }

    private fun stored() {
        bitBuffer = 0
        bitCount = 0
        val length = bits(16)
        bits(16) // one's complement of the length
        repeat(length) { write(input[position++]) }
    }

    private fun decode(huffman: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (length in 1 until 16) {
            code = code or bits(1)
            val count = huffman.counts[length]
            if (code - first < count) return huffman.symbols[index + code - first]
            index += count
            first = (first + count) shl 1
            code = code shl 1
        }
        error("Invalid Huffman code")
    }

    private fun codes(literals: Huffman, distances: Huffman) {
        while (true) {
            val symbol = decode(literals)
            if (symbol == 256) return
            if (symbol < 256) {
                write(symbol.toByte())
                continue
            }
            val i = symbol - 257
            val length = LENGTH_BASE[i] + bits(LENGTH_EXTRA[i])
            val d = decode(distances)
            val distance = DISTANCE_BASE[d] + bits(DISTANCE_EXTRA[d])
            require(distance <= size) { "Invalid distance" }
            repeat(length) { write(output[size - distance]) }
        }
    }

    private fun dynamic() {
        val literalCount = bits(5) + 257
        val distanceCount = bits(5) + 1
        val codeCount = bits(4) + 4

        val codeLengths = IntArray(19)
        for (i in 0 until codeCount) codeLengths[CODE_ORDER[i]] = bits(3)
        val codeHuffman = Huffman(codeLengths)

        val lengths = IntArray(literalCount + distanceCount)
        var i = 0
        while (i < lengths.size) {
            val symbol = decode(codeHuffman)
            if (symbol < 16) {
                lengths[i++] = symbol
                continue
            }
            val value = if (symbol == 16) lengths[i - 1] else 0
            val times = when (symbol) {
                16 -> 3 + bits(2)
                17 -> 3 + bits(3)
                else -> 11 + bits(7)
            }
            repeat(times) { lengths[i++] = value }
        }
        codes(
            Huffman(lengths.copyOfRange(0, literalCount)),
            Huffman(lengths.copyOfRange(literalCount, lengths.size)),
        )
    }
}

private const val MAX_OUTPUT = 4 * 1024 * 1024

private val FIXED_LITERALS = Huffman(
    IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 }
)
private val FIXED_DISTANCES = Huffman(IntArray(30) { 5 })

private val LENGTH_BASE = intArrayOf(
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
    35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
)
private val LENGTH_EXTRA = intArrayOf(
    0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
    3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
)
private val DISTANCE_BASE = intArrayOf(
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
    257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
)
private val DISTANCE_EXTRA = intArrayOf(
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
    7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13,
)
private val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
