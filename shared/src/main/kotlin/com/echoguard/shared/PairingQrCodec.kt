package com.echoguard.shared

/**
 * 纯离线跨端配对二维码矩阵生成与配对串智能解析器（ISO/IEC 18004 Byte Mode, EC-L, Ver 1..5）。
 * 零第三方二维码库依赖，可在手机/桌面主端渲染标准 QR 码，并在手表/伴侣屏端宽容解析剪贴板文本。
 */
object PairingQrCodec {
    data class ParsedPairing(
        val host: String?,
        val code: String?
    )

    private val ipv4Regex = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})\b""")
    private val codeGroupRegex = Regex("""(?<![A-Za-z0-9])([A-Za-z0-9]{4}(?:[\s-]?[A-Za-z0-9]{4}){3})(?![A-Za-z0-9])""")

    fun formatUri(host: String, code: String, port: Int = 45820): String {
        val cleanHost = host.trim()
        val displayCode = runCatching { AuthenticatedSyncCodec.displayCode(code) }
            .getOrElse { code.uppercase().replace(Regex("[\\s-]"), "").chunked(4).joinToString("-") }
        return "EGPAIR://$cleanHost:$port?code=$displayCode"
    }

    /**
     * 从 EGPAIR URI 或「地址 + 连接码」混排剪贴板文本中安全提取局域网 IPv4 与 16 位规范连接码。
     */
    fun parsePayload(raw: String): ParsedPairing? {
        if (raw.isBlank()) return null
        val host = ipv4Regex.findAll(raw)
            .map { it.groupValues[1] }
            .firstOrNull { isValidIpv4(it) }

        val code = codeGroupRegex.findAll(raw)
            .mapNotNull { m -> runCatching { AuthenticatedSyncCodec.displayCode(m.groupValues[1]) }.getOrNull() }
            .firstOrNull()

        if (host == null && code == null) return null
        return ParsedPairing(host = host, code = code)
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            val v = p.toIntOrNull() ?: return@all false
            v in 0..255
        }
    }

    private data class QrSpec(
        val version: Int,
        val size: Int,
        val dataBytes: Int,
        val ecBytes: Int,
        val aligns: IntArray
    )

    // EC Level L, Versions 1..5 (均只含 1 个 Reed-Solomon 码块，最大支持 106 UTF-8 字节)
    private val specs = arrayOf(
        QrSpec(1, 21, 19, 7, intArrayOf()),
        QrSpec(2, 25, 34, 10, intArrayOf(6, 18)),
        QrSpec(3, 29, 55, 15, intArrayOf(6, 22)),
        QrSpec(4, 33, 80, 20, intArrayOf(6, 26)),
        QrSpec(5, 37, 108, 26, intArrayOf(6, 30))
    )

    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x >= 256) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            gfExp[i] = gfExp[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    private fun rsComputeEc(data: IntArray, ecCount: Int): IntArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecCount) {
            val next = IntArray(gen.size + 1)
            val root = gfExp[i]
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
        }
        val rem = IntArray(data.size + ecCount)
        System.arraycopy(data, 0, rem, 0, data.size)
        for (i in data.indices) {
            val factor = rem[i]
            if (factor != 0) {
                for (j in 1 until gen.size) {
                    rem[i + j] = rem[i + j] xor gfMul(gen[j], factor)
                }
            }
        }
        return rem.copyOfRange(data.size, data.size + ecCount)
    }

    fun encodeQr(text: String): Array<BooleanArray> {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val spec = specs.firstOrNull { 4 + 8 + utf8.size * 8 <= it.dataBytes * 8 } ?: specs.last()
        val maxBytes = minOf(utf8.size, spec.dataBytes - 2)

        val bits = ArrayList<Int>(spec.dataBytes * 8)
        fun pushBits(value: Int, count: Int) {
            for (shift in count - 1 downTo 0) {
                bits.add((value ushr shift) and 1)
            }
        }

        // Byte mode (0100) + 8-bit length
        pushBits(0b0100, 4)
        pushBits(maxBytes, 8)
        for (i in 0 until maxBytes) {
            pushBits(utf8[i].toInt() and 0xFF, 8)
        }
        val capacityBits = spec.dataBytes * 8
        val term = minOf(4, capacityBits - bits.size)
        repeat(term) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val data = IntArray(spec.dataBytes)
        var byteIdx = 0
        while (byteIdx * 8 < bits.size) {
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or bits[byteIdx * 8 + b]
            }
            data[byteIdx++] = v
        }
        var padToggle = false
        while (byteIdx < spec.dataBytes) {
            data[byteIdx++] = if (padToggle) 0x11 else 0xEC
            padToggle = !padToggle
        }

        val ec = rsComputeEc(data, spec.ecBytes)
        val allBytes = IntArray(data.size + ec.size)
        System.arraycopy(data, 0, allBytes, 0, data.size)
        System.arraycopy(ec, 0, allBytes, data.size, ec.size)

        val size = spec.size
        val baseModules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        fun setFunc(r: Int, c: Int, v: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                baseModules[r][c] = v
                isFunction[r][c] = true
            }
        }

        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val dark = dr in 0..6 && dc in 0..6 && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                        )
                    setFunc(r, c, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, size - 7)
        drawFinder(size - 7, 0)

        for (ar in spec.aligns) {
            for (ac in spec.aligns) {
                if ((ar <= 8 && ac <= 8) || (ar <= 8 && ac >= size - 9) || (ar >= size - 9 && ac <= 8)) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dark = dr == -2 || dr == 2 || dc == -2 || dc == 2 || (dr == 0 && dc == 0)
                        setFunc(ar + dr, ac + dc, dark)
                    }
                }
            }
        }

        for (i in 8 until size - 8) {
            if (!isFunction[6][i]) setFunc(6, i, i % 2 == 0)
            if (!isFunction[i][6]) setFunc(i, 6, i % 2 == 0)
        }

        setFunc(4 * spec.version + 9, 8, true)

        // Reserve Format Info areas before writing codewords
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in 0 until 8) isFunction[8][size - 1 - i] = true
        for (i in 0 until 7) isFunction[size - 1 - i][8] = true

        // Place data + EC bits in standard Zigzag order
        var bitPtr = 0
        val totalBits = allBytes.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            val rows = if (upward) (size - 1 downTo 0) else (0 until size)
            for (r in rows) {
                for (dc in 0..1) {
                    val c = col - dc
                    if (!isFunction[r][c]) {
                        val bit = if (bitPtr < totalBits) {
                            ((allBytes[bitPtr ushr 3] ushr (7 - (bitPtr and 7))) and 1) == 1
                        } else false
                        baseModules[r][c] = bit
                        bitPtr++
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // Choose optimal mask (0..7)
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestGrid = baseModules
        for (maskId in 0..7) {
            val grid = Array(size) { r -> BooleanArray(size) { c -> baseModules[r][c] } }
            for (r in 0 until size) {
                for (c in 0 until size) {
                    if (!isFunction[r][c] && maskCondition(maskId, r, c)) {
                        grid[r][c] = !grid[r][c]
                    }
                }
            }
            drawFormatInfo(grid, size, maskId)
            val penalty = evaluatePenalty(grid, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = maskId
                bestGrid = grid
            }
        }
        drawFormatInfo(bestGrid, size, bestMask)
        return bestGrid
    }

    private fun maskCondition(maskId: Int, r: Int, c: Int): Boolean = when (maskId) {
        0 -> (r + c) % 2 == 0
        1 -> r % 2 == 0
        2 -> c % 3 == 0
        3 -> (r + c) % 3 == 0
        4 -> (r / 2 + c / 3) % 2 == 0
        5 -> (r * c) % 2 + (r * c) % 3 == 0
        6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
        else -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
    }

    private fun drawFormatInfo(grid: Array<BooleanArray>, size: Int, maskId: Int) {
        // EC Level L = 01
        val data = (0b01 shl 3) or maskId
        var rem = data shl 10
        for (i in 4 downTo 0) {
            if ((rem and (1 shl (i + 10))) != 0) {
                rem = rem xor (0x537 shl i)
            }
        }
        val fmt = ((data shl 10) or rem) xor 0x5412

        fun bit(pos: Int): Boolean = ((fmt ushr pos) and 1) == 1

        // Copy 1: top-left
        for (i in 0..5) grid[8][i] = bit(14 - i)
        grid[8][7] = bit(8)
        grid[8][8] = bit(7)
        grid[7][8] = bit(6)
        for (i in 0..5) grid[5 - i][8] = bit(5 - i)

        // Copy 2: bottom-left & top-right
        for (i in 0..6) grid[size - 1 - i][8] = bit(14 - i)
        for (i in 0..7) grid[8][size - 8 + i] = bit(7 - i)
    }

    private fun evaluatePenalty(grid: Array<BooleanArray>, size: Int): Int {
        var score = 0
        for (r in 0 until size) {
            var runLen = 1
            var prev = grid[r][0]
            for (c in 1 until size) {
                if (grid[r][c] == prev) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = grid[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (c in 0 until size) {
            var runLen = 1
            var prev = grid[0][c]
            for (r in 1 until size) {
                if (grid[r][c] == prev) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = grid[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (r in 0 until size - 1) {
            for (c in 0 until size - 1) {
                val b = grid[r][c]
                if (grid[r][c + 1] == b && grid[r + 1][c] == b && grid[r + 1][c + 1] == b) {
                    score += 3
                }
            }
        }
        var darkCount = 0
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (grid[r][c]) darkCount++
            }
        }
        val pct = (darkCount * 100) / (size * size)
        val diff = kotlin.math.abs(pct - 50)
        score += (diff / 5) * 10
        return score
    }
}
