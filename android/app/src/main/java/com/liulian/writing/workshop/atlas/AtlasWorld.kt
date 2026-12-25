package com.liulian.writing

import kotlin.math.*
import kotlin.random.Random

internal enum class AtlasTemplate(val label: String) {
    Relief("山河"), Realms("疆域"), Blank("空白");

    fun create(paper: AtlasPaper, seed: Int): AtlasMap = when (this) {
        Blank -> AtlasMap("", paper = paper)
        else -> AtlasWorld(paper, seed, this == Realms).draw()
    }
}

// 栅格只用于划分大陆与流域。存入图册的是独立的闭合轮廓、笔画和题字，不依赖种子再生成。
private class AtlasWorld(val paper: AtlasPaper, seed: Int, val realms: Boolean) {
    private val random = Random(seed)
    private val w = paper.width / 5
    private val h = paper.height / 5
    private val cells = IntArray(w * h)
    private val depth = IntArray(cells.size)
    private val sides = intArrayOf(1, w, -1, -w)
    private val sea = if (realms) 0xff486869.toInt() else 0xff324f62.toInt()
    private val colors = if (realms) listOf(0xe5ce93, 0xe8a87d, 0xa5bf94, 0xd2ac9b, 0xa3cabe, 0xcfba84, 0xbab5cf, 0xecc371, 0xcdd999)
        else listOf(0xe2e6dc, 0xb2c19e, 0xe1af6f, 0xaaba79, 0xe6ca91, 0xc68c58, 0x82aa81, 0xc3bc7b, 0xe2bd83)
    private val names = if (realms) listOf("朔州", "云川", "东陆", "西岐", "中州", "离原", "苍梧", "南越", "瀛洲")
        else listOf("霜原", "云麓", "赤砾", "栖霞", "归墟", "落日", "青岚", "南泽", "长风")
    private val marks = mutableListOf<AtlasMark>()
    private fun point(i: Int) = AtlasPoint((i % w + .5f) * 5, (i / w + .5f) * 5)
    private fun pick(range: Float) = (random.nextFloat() * 2 - 1) * range
    private fun mark(tool: AtlasTool, points: List<AtlasPoint>, rgb: Int, size: Float, text: String = "", seal: AtlasSeal = AtlasSeal.City) {
        marks += AtlasMark(tool, points, rgb or -0x1000000, size, seal = seal, text = text, engraved = true)
    }

    // 对同一张连续噪声场采样：海岸起伏较大，内陆分界的曲折更轻，边界两侧共用顶点。
    private class Noise(random: Random) {
        private val values = FloatArray(128 * 128) { random.nextFloat() * 2 - 1 }
        private fun value(x: Int, y: Int) = values[(y and 127) * 128 + (x and 127)]
        private fun smooth(t: Float) = t * t * (3 - 2 * t)
        fun at(x: Float, y: Float): Float {
            val i = floor(x).toInt()
            val j = floor(y).toInt()
            val u = smooth(x - i)
            val v = smooth(y - j)
            fun row(r: Int) = value(i, r) * (1 - u) + value(i + 1, r) * u
            return row(j) * (1 - v) + row(j + 1) * v
        }
        fun field(x: Float, y: Float) = at(x * 5, y * 5) + .47f * at(x * 12, y * 12) +
            .24f * at(x * 27, y * 27) + .13f * at(x * 55, y * 55) + .07f * at(x * 105, y * 105)
    }

    private data class Mass(val x: Float, val y: Float, val rx: Float, val ry: Float) {
        fun distance(u: Float, v: Float): Float {
            val dx = (u - x) / rx
            val dy = (v - y) / ry
            return dx * dx + dy * dy
        }
    }

    private fun divide() {
        val warpX = Noise(random)
        val warpY = Noise(random)
        val coast = Noise(random)
        val land = buildList {
            if (realms) {
                add(Mass(.5f, .48f, .335f, .36f))
                repeat(7) {
                    val a = it * 2 * PI / 7 + pick(.24f)
                    add(Mass(.5f + .414f * cos(a).toFloat(), .5f + .414f * sin(a).toFloat(), .067f + pick(.023f), .081f + pick(.025f)))
                }
            } else {
                for (x in listOf(.25f, .75f)) for (y in listOf(.255f, .745f)) {
                    add(Mass(x + pick(.045f), y + pick(.045f), .212f + pick(.045f), .216f + pick(.045f)))
                }
                add(Mass(.5f, .5f, .083f, .097f))
            }
            repeat(14) { add(Mass(.5f + pick(.423f), .5f + pick(.427f), .032f + pick(.019f), .032f + pick(.019f))) }
        }
        val sites = List(9) { Mass(.21f + it % 3 * .29f + pick(.089f), .19f + it / 3 * .31f + pick(.084f), 1f, 1f) }
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val u = x.toFloat() / w
            val v = y.toFloat() / h
            val dx = warpX.field(u, v)
            val dy = warpY.field(u, v)
            val edge = min(min(u, 1 - u), min(v, 1 - v))
            val roughness = coast.field(u * 2.7f, v * 2.7f)
            val limit = .95f + .57f * coast.field(u, v) + .24f * roughness - max(0f, .1f - edge) * 18
            if (land.none { it.distance(u + .06f * dx, v + .06f * dy) < limit }) continue
            val zone = sites.indices.minBy { sites[it].distance(u - .046f * dx, v - .046f * dy) }
            cells[y * w + x] = zone + 1
        }
    }

    // 沿陆地右手侧的有向边走一圈；对角接触时优先右转，避免把两个岛缝成一块。
    private fun outlines() {
        val visited = IntArray(cells.size)
        val corners = intArrayOf(1, w + 1, w, 0)
        for (start in cells.indices) {
            val zone = cells[start]
            if (zone == 0) continue
            for (side in 0..3) {
                if (cells[start + sides[side]] == zone || visited[start] and (1 shl side) != 0) continue
                var i = start
                var d = side
                val path = mutableListOf<AtlasPoint>()
                var area = 0
                do {
                    visited[i] = visited[i] or (1 shl d)
                    val corner = i + corners[d]
                    val x = corner % w
                    val y = corner / w
                    if (d == 0) area += x else if (d == 2) area -= x
                    path.add(AtlasPoint(x * 5f, y * 5f))
                    val forward = sides[(d + 1) % 4]
                    when {
                        cells[i + forward] != zone -> d = (d + 1) % 4
                        cells[i + forward + sides[d]] == zone -> { i += forward + sides[d]; d = (d + 3) % 4 }
                        else -> i += forward
                    }
                } while (i != start || d != side)
                if (area < 9) continue
                // 以相邻三个角点的重心消除像素阶梯。相邻地区按相反顺序使用同样的坐标。
                val smooth = path.indices.map { k ->
                    (path[(k + path.lastIndex) % path.size] + path[k] + path[(k + 1) % path.size]) * (1f / 3)
                }
                mark(AtlasTool.Land, smooth, colors[zone - 1], if (realms) 3f else 2f)
            }
        }
    }

    // 到最近海岸的距离用于寻找腹地、安排地名，河道只沿严格下降的路径入海。
    private fun survey(): List<Int> {
        val queue = IntArray(cells.size)
        var end = 0
        for (i in cells.indices) if (cells[i] != 0 && sides.any { cells[i + it] == 0 }) {
            queue[end++] = i
            depth[i] = 1
        }
        var head = 0
        while (head < end) {
            val i = queue[head++]
            for (step in sides) if (cells[i + step] != 0 && depth[i + step] == 0) {
                depth[i + step] = depth[i] + 1
                queue[end++] = i + step
            }
        }
        val anchors = mutableListOf<Int>()
        for (zone in 1..9) {
            var best = -1
            var score = 0
            for (i in cells.indices) {
                if (cells[i] != zone || depth[i] < 10) continue
                var margin = 1
                while (margin < 24 && sides.all { cells.getOrNull(i + it * margin) == zone }) margin++
                val rank = margin * 3 + depth[i]
                if (rank > score && anchors.none { point(it).distance(point(i)) < 204f }) {
                    score = rank
                    best = i
                }
            }
            if (best >= 0) anchors += best
        }
        return anchors
    }

    private fun rivers(anchors: List<Int>) {
        for (center in anchors) {
            var i = center
            val path = mutableListOf<AtlasPoint>()
            while (depth[i] > 0) {
                path += point(i)
                val options = sides.filter { depth[i + it] < depth[i] }
                i += options.random(random)
            }
            path += point(i)
            if (path.size <= 16) continue
            // 在河谷中心线两侧摆动，越接近河口越收窄，避免跨越邻近海湾。
            val bends = mutableListOf(path.first())
            val phase = pick(PI.toFloat())
            for (k in 3 until path.lastIndex step 3) {
                val tangent = path[min(k + 3, path.lastIndex)] - path[k - 3]
                val normal = AtlasPoint(-tangent.y, tangent.x) * (1f / tangent.distance(AtlasPoint(0f, 0f)).coerceAtLeast(1f))
                val width = min(21f, min(k, path.lastIndex - k) * 3f)
                bends += path[k] + normal * (width * (.73f * sin(k * .33f + phase) + pick(.39f)))
            }
            bends += path.last()
            mark(AtlasTool.River, bends, 0x376d84, 6f)
        }
    }

    private fun terrain(anchors: List<Int>) {
        val used = mutableListOf<AtlasPoint>()
        repeat(460) {
            val i = random.nextInt(cells.size)
            if (depth[i] < 11) return@repeat
            val p = point(i)
            if (anchors.any { point(it).distance(p) < 105 } || used.any { it.distance(p) < 85 }) return@repeat
            val kind = when (cells[i]) {
                1 -> AtlasTool.Ridge
                3, 6, 9 -> if (random.nextBoolean()) AtlasTool.Dunes else AtlasTool.Ridge
                else -> if (random.nextInt(3) == 0) AtlasTool.Ridge else AtlasTool.Pines
            }
            val color = when (kind) {
                AtlasTool.Ridge -> 0x51463b
                AtlasTool.Dunes -> 0x996637
                else -> 0x325842
            }
            val size = if (kind == AtlasTool.Ridge) 52f else 37f
            val path = mutableListOf(p)
            val step = if (random.nextBoolean()) 7 else -7
            val slope = random.nextInt(-5, 6)
            var cursor = i
            repeat(random.nextInt(2, 6)) {
                val next = cursor + step + w * (slope + random.nextInt(-4, 5))
                if (depth.getOrElse(next) { 0 } >= 7 && anchors.none { point(it).distance(point(next)) < 98 }) {
                    path.add(point(next))
                    cursor = next
                }
            }
            used.addAll(path)
            mark(kind, path, color, size)
        }
    }

    fun draw(): AtlasMap {
        divide()
        outlines()
        val anchors = survey()
        if (!realms) {
            rivers(anchors)
            terrain(anchors)
        }
        for (i in anchors) {
            val p = point(i)
            val zone = cells[i] - 1
            if (!realms) mark(AtlasTool.Stamp, listOf(p), 0x8a3222, 44f, seal = if (zone == 4) AtlasSeal.Temple else AtlasSeal.City)
            val label = if (realms) p else p + AtlasPoint(0f, 47f)
            mark(AtlasTool.Text, listOf(label), 0x2b3029, if (realms) 51f else 39f, names[zone])
        }
        mark(AtlasTool.Stamp, listOf(AtlasPoint(paper.width - 84f, 88f)), 0xffe7ae, 108f, seal = AtlasSeal.North)
        return AtlasMap(if (realms) "九州疆域图" else "山海舆图", paper = paper, background = sea, marks = marks.toList())
    }
}
