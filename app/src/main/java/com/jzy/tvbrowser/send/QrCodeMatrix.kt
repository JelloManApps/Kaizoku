package com.jzy.tvbrowser.send

import android.graphics.Bitmap
import android.graphics.Color
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin dependency-free QR Code encoder (Byte mode, ECC Level L, Versions 1..6).
 * Supports up to 134 UTF-8 bytes — plenty for local LAN Phone-to-TV URLs like "http://192.168.1.42:8765".
 */
object QrCodeMatrix {

    data class Matrix(val size: Int, val modules: BooleanArray) {
        fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val totalCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val alignCenters: IntArray,
    ) {
        val dataCodewords: Int get() = totalCodewords - ecCodewordsPerBlock * numBlocks
    }

    // Standard ISO/IEC 18004 Level-L specs (Versions 1..6, up to 134 byte-mode chars)
    private val SPECS = arrayOf(
        VersionSpec(1, 21, 26, 7, 1, intArrayOf()),
        VersionSpec(2, 25, 44, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 29, 70, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 33, 100, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 37, 134, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 41, 172, 18, 2, intArrayOf(6, 34)),
    )

    // Precomputed GF(256) tables with primitive polynomial 0x11D
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun encode(text: String): Matrix {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        // Byte mode header = 4 bits mode + 8 bits length + 8*N data bits (+ up to 4 terminator bits)
        val requiredDataBytes = 2 + bytes.size
        val spec = SPECS.firstOrNull { it.dataCodewords >= requiredDataBytes }
            ?: throw IllegalArgumentException("QR payload too long (${bytes.size} bytes)")

        val dataCodewords = buildDataCodewords(bytes, spec.dataCodewords)
        val allCodewords = interleaveWithEcc(dataCodewords, spec)

        val size = spec.size
        val modules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        fun setFn(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }

        // Finder patterns + separators
        drawFinder(0, 0, size, ::setFn)
        drawFinder(size - 7, 0, size, ::setFn)
        drawFinder(0, size - 7, size, ::setFn)

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2 == 0)
            setFn(i, 6, dark)
            setFn(6, i, dark)
        }

        // Alignment patterns
        for (cy in spec.alignCenters) {
            for (cx in spec.alignCenters) {
                val overlapsFinder = (cx == 6 && cy == 6) ||
                    (cx == 6 && cy == size - 7) ||
                    (cx == size - 7 && cy == 6)
                if (!overlapsFinder) {
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFn(cx + dx, cy + dy, d != 1)
                        }
                    }
                }
            }
        }

        // Reserve format info strips + dark module
        for (i in 0..8) {
            if (i != 6) {
                setFn(8, i, false)
                setFn(i, 8, false)
            }
        }
        for (i in 0 until 8) setFn(size - 1 - i, 8, false)
        for (i in 0 until 7) setFn(8, size - 1 - i, false)
        setFn(8, size - 8, true) // Dark module

        // Place data bits in zigzag columns
        var bitIdx = 0
        val totalBits = allCodewords.size * 8
        var upward = true
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                val y = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val x = right - j
                    if (!isFunction[y * size + x]) {
                        val dark = if (bitIdx < totalBits) {
                            ((allCodewords[bitIdx ushr 3] ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        modules[y * size + x] = dark
                        bitIdx++
                    }
                }
            }
            upward = !upward
            right -= 2
        }

        // Pick best mask 0..7 using standard penalty check
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = modules
        for (mask in 0 until 8) {
            val trial = modules.copyOf()
            applyMask(trial, isFunction, size, mask)
            writeFormatBits(trial, size, mask)
            val p = penaltyScore(trial, size)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMask = mask
                bestModules = trial
            }
        }
        return Matrix(size, bestModules)
    }

    fun renderBitmap(
        text: String,
        pixelSize: Int = 360,
        darkColor: Int = Color.parseColor("#050508"),
        lightColor: Int = Color.parseColor("#F4F6FF"),
        quietZoneModules: Int = 3,
    ): Bitmap {
        val qr = encode(text)
        val totalModules = qr.size + quietZoneModules * 2
        val cellPx = (pixelSize / totalModules).coerceAtLeast(2)
        val finalSize = cellPx * totalModules
        val pixels = IntArray(finalSize * finalSize) { lightColor }

        for (my in 0 until qr.size) {
            for (mx in 0 until qr.size) {
                if (qr.get(mx, my)) {
                    val px0 = (mx + quietZoneModules) * cellPx
                    val py0 = (my + quietZoneModules) * cellPx
                    for (dy in 0 until cellPx) {
                        val rowOffset = (py0 + dy) * finalSize + px0
                        for (dx in 0 until cellPx) {
                            pixels[rowOffset + dx] = darkColor
                        }
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, finalSize, finalSize, Bitmap.Config.ARGB_8888)
    }

    private fun drawFinder(ox: Int, oy: Int, size: Int, setFn: (Int, Int, Boolean) -> Unit) {
        for (dy in -1..7) {
            for (dx in -1..7) {
                val x = ox + dx
                val y = oy + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val inBox = dx in 0..6 && dy in 0..6
                val dark = inBox && (dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4))
                setFn(x, y, dark)
            }
        }
    }

    private fun buildDataCodewords(bytes: ByteArray, capacity: Int): IntArray {
        val bits = ArrayList<Int>(capacity * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        pushBits(0b0100, 4) // Byte mode indicator
        pushBits(bytes.size, 8)
        for (b in bytes) pushBits(b.toInt() and 0xFF, 8)

        val maxBits = capacity * 8
        val term = minOf(4, maxBits - bits.size)
        repeat(term) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val out = IntArray(capacity)
        var idx = 0
        while (idx * 8 < bits.size) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[idx * 8 + b]
            out[idx++] = v
        }
        var padToggle = true
        while (idx < capacity) {
            out[idx++] = if (padToggle) 0xEC else 0x11
            padToggle = !padToggle
        }
        return out
    }

    private fun interleaveWithEcc(data: IntArray, spec: VersionSpec): IntArray {
        val blockDataLen = spec.dataCodewords / spec.numBlocks
        val ecLen = spec.ecCodewordsPerBlock
        val gen = rsGenerator(ecLen)

        val dataBlocks = Array(spec.numBlocks) { b ->
            data.copyOfRange(b * blockDataLen, (b + 1) * blockDataLen)
        }
        val ecBlocks = Array(spec.numBlocks) { b -> rsRemainder(dataBlocks[b], gen) }

        val out = IntArray(spec.totalCodewords)
        var pos = 0
        for (i in 0 until blockDataLen) {
            for (b in 0 until spec.numBlocks) out[pos++] = dataBlocks[b][i]
        }
        for (i in 0 until ecLen) {
            for (b in 0 until spec.numBlocks) out[pos++] = ecBlocks[b][i]
        }
        return out
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsRemainder(data: IntArray, gen: IntArray): IntArray {
        val ecLen = gen.size - 1
        val rem = IntArray(ecLen)
        for (d in data) {
            val factor = d xor rem[0]
            for (i in 0 until ecLen - 1) rem[i] = rem[i + 1]
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecLen) {
                    rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
                }
            }
        }
        return rem
    }

    private fun applyMask(modules: BooleanArray, isFunction: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunction[y * size + x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (y / 2 + x / 3) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                }
                if (invert) modules[y * size + x] = !modules[y * size + x]
            }
        }
    }

    private fun writeFormatBits(modules: BooleanArray, size: Int, mask: Int) {
        // Level L format indicator = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0

        for (i in 0..5) modules[i * size + 8] = bit(i)
        modules[7 * size + 8] = bit(6)
        modules[8 * size + 8] = bit(7)
        modules[8 * size + 7] = bit(8)
        for (i in 9..14) modules[8 * size + (14 - i)] = bit(i)

        for (i in 0..7) modules[8 * size + (size - 1 - i)] = bit(i)
        for (i in 8..14) modules[(size - 15 + i) * size + 8] = bit(i)
        modules[(size - 8) * size + 8] = true
    }

    private fun penaltyScore(modules: BooleanArray, size: Int): Int {
        var score = 0
        // Rule 1: runs of 5+ same-colored modules in rows & cols
        for (y in 0 until size) {
            var run = 1
            for (x in 1 until size) {
                if (modules[y * size + x] == modules[y * size + x - 1]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score++
                } else {
                    run = 1
                }
            }
        }
        for (x in 0 until size) {
            var run = 1
            for (y in 1 until size) {
                if (modules[y * size + x] == modules[(y - 1) * size + x]) {
                    run++
                    if (run == 5) score += 3 else if (run > 5) score++
                } else {
                    run = 1
                }
            }
        }
        // Rule 2: 2x2 solid blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    score += 3
                }
            }
        }
        return score
    }
}
