package com.ozara.plus.utils

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * Compact standard ISO/IEC 18004 QR Code (Version 4-L, 33x33, Byte mode up to 78 UTF-8 bytes)
 * generator implemented in pure Kotlin with zero third-party dependency overhead.
 */
object OzaraQrGenerator {

    private const val SIZE = 33 // Version 4: 17 + 4*4 = 33
    private const val DATA_CODEWORDS = 80
    private const val EC_CODEWORDS = 20

    fun createQrBitmap(
        content: String,
        sizePx: Int = 520,
        fgColor: Int = Color.BLACK,
        bgColor: Int = Color.WHITE
    ): Bitmap {
        val bytes = content.toByteArray(Charsets.UTF_8).let {
            if (it.size > 78) it.copyOf(78) else it
        }
        val codewords = encodeDataCodewords(bytes)
        val ec = computeReedSolomonEc(codewords, EC_CODEWORDS)
        val fullBits = BooleanArray((DATA_CODEWORDS + EC_CODEWORDS) * 8)
        var bitPos = 0
        for (b in codewords + ec) {
            for (bit in 7 downTo 0) {
                fullBits[bitPos++] = ((b.toInt() ushr bit) and 1) != 0
            }
        }

        val matrix = Array(SIZE) { BooleanArray(SIZE) }
        val isFunction = Array(SIZE) { BooleanArray(SIZE) }
        drawFunctionPatterns(matrix, isFunction)
        placeDataBits(matrix, isFunction, fullBits)
        // Use fixed mask pattern 2 ((row + col) % 3 == 0) which is fast and high-contrast
        applyMask(matrix, isFunction, maskId = 2)
        drawFormatBits(matrix, isFunction, maskId = 2)

        val quiet = 3
        val totalModules = SIZE + quiet * 2
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fgColor
            style = Paint.Style.FILL
        }
        val modSize = sizePx.toFloat() / totalModules
        for (r in 0 until SIZE) {
            for (c in 0 until SIZE) {
                if (matrix[r][c]) {
                    val left = (c + quiet) * modSize
                    val top = (r + quiet) * modSize
                    canvas.drawRect(left, top, left + modSize + 0.5f, top + modSize + 0.5f, paint)
                }
            }
        }
        return bmp
    }

    private fun encodeDataCodewords(data: ByteArray): ByteArray {
        val bits = ArrayList<Boolean>(DATA_CODEWORDS * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add(((value ushr i) and 1) != 0)
        }
        pushBits(0b0100, 4) // Byte mode
        pushBits(data.size, 8) // Char count (8 bits for V4)
        for (b in data) pushBits(b.toInt() and 0xFF, 8)
        val maxBits = DATA_CODEWORDS * 8
        val term = (maxBits - bits.size).coerceAtMost(4)
        pushBits(0, term)
        while (bits.size % 8 != 0) bits.add(false)
        var padToggle = true
        while (bits.size < maxBits) {
            pushBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }
        return ByteArray(DATA_CODEWORDS) { i ->
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or (if (bits[i * 8 + b]) 1 else 0)
            }
            v.toByte()
        }
    }

    private fun computeReedSolomonEc(data: ByteArray, ecLen: Int): ByteArray {
        val poly = IntArray(ecLen)
        poly[ecLen - 1] = 1
        var root = 1
        for (i in 0 until ecLen) {
            for (j in 0 until ecLen) {
                poly[j] = gfMul(poly[j], root)
                if (j + 1 < ecLen) poly[j] = poly[j] xor poly[j + 1]
            }
            root = gfMul(root, 2)
        }

        val result = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor result[0]
            System.arraycopy(result, 1, result, 0, ecLen - 1)
            result[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                result[j] = result[j] xor gfMul(poly[j], factor)
            }
        }
        return ByteArray(ecLen) { result[it].toByte() }
    }

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        var a = x
        var b = y
        for (i in 0 until 8) {
            if ((b and 1) != 0) z = z xor a
            val hi = (a and 0x80) != 0
            a = (a shl 1) and 0xFF
            if (hi) a = a xor 0x1D
            b = b ushr 1
        }
        return z
    }

    private fun drawFunctionPatterns(m: Array<BooleanArray>, fn: Array<BooleanArray>) {
        fun setFn(r: Int, c: Int, v: Boolean) {
            if (r in 0 until SIZE && c in 0 until SIZE) {
                m[r][c] = v
                fn[r][c] = true
            }
        }
        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val rr = top + dr
                    val cc = left + dc
                    if (rr !in 0 until SIZE || cc !in 0 until SIZE) continue
                    val dist = maxOf(kotlin.math.abs(dr - 3), kotlin.math.abs(dc - 3))
                    setFn(rr, cc, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(0, 0)
        drawFinder(0, SIZE - 7)
        drawFinder(SIZE - 7, 0)

        // Timing patterns
        for (i in 8 until SIZE - 8) {
            setFn(6, i, i % 2 == 0)
            setFn(i, 6, i % 2 == 0)
        }
        // Version 4 alignment pattern center at (26, 26)
        val center = SIZE - 7
        for (dr in -2..2) {
            for (dc in -2..2) {
                val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                setFn(center + dr, center + dc, dist != 1)
            }
        }
        // Dark module + format reservation
        setFn(SIZE - 8, 8, true)
        for (i in 0..8) {
            if (i != 6) {
                fn[8][i] = true
                fn[i][8] = true
            }
        }
        for (i in SIZE - 8 until SIZE) fn[8][i] = true
        for (i in SIZE - 7 until SIZE) fn[i][8] = true
    }

    private fun placeDataBits(m: Array<BooleanArray>, fn: Array<BooleanArray>, bits: BooleanArray) {
        var idx = 0
        var upward = true
        var right = SIZE - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until SIZE) {
                val r = if (upward) SIZE - 1 - vert else vert
                for (j in 0..1) {
                    val c = right - j
                    if (!fn[r][c]) {
                        m[r][c] = if (idx < bits.size) bits[idx++] else false
                    }
                }
            }
            upward = !upward
            right -= 2
        }
    }

    private fun applyMask(m: Array<BooleanArray>, fn: Array<BooleanArray>, maskId: Int) {
        for (r in 0 until SIZE) {
            for (c in 0 until SIZE) {
                if (!fn[r][c]) {
                    val flip = when (maskId) {
                        0 -> (r + c) % 2 == 0
                        2 -> c % 3 == 0
                        else -> (r + c) % 2 == 0
                    }
                    if (flip) m[r][c] = !m[r][c]
                }
            }
        }
    }

    private fun drawFormatBits(m: Array<BooleanArray>, fn: Array<BooleanArray>, maskId: Int) {
        // EC Level L = 01
        val data = (1 shl 3) or maskId
        var rem = data
        for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) m[8][i] = ((bits ushr i) and 1) != 0
        m[8][7] = ((bits ushr 6) and 1) != 0
        m[8][8] = ((bits ushr 7) and 1) != 0
        m[7][8] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) m[14 - i][8] = ((bits ushr i) and 1) != 0

        for (i in 0..7) m[SIZE - 1 - i][8] = ((bits ushr i) and 1) != 0
        for (i in 8..14) m[8][SIZE - 15 + i] = ((bits ushr i) and 1) != 0
    }
}
