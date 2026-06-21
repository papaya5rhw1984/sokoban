package com.ryu.sokoban

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import com.ryu.sokoban.ui.AppTheme
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

// ---- Fixed level set (ported from LEVELS in source HTML) ----
private val LEVELS: List<List<String>> = listOf(
    listOf("#####", "#@\$.#", "#####"),
    listOf("######", "#    #", "# \$. #", "# \$. #", "#  @ #", "######"),
    listOf("#######", "#  .  #", "# \$\$\$ #", "# . . #", "#  @  #", "#######"),
    listOf("########", "#  .   #", "#  \$   #", "#.\$@\$ .#", "#  \$   #", "#  .   #", "########"),
    listOf(" ##### ", "##   ##", "# \$.\$ #", "# .@. #", "# \$.\$ #", "##   ##", " ##### "),
    listOf("########", "#   ...#", "# \$\$\$ @#", "#      #", "########"),
    listOf("#######", "#.. ..#", "#     #", "#\$\$ \$\$#", "#  @  #", "#     #", "#######"),
    listOf("########", "#.  \$ .#", "#  \$@\$ #", "#. \$  .#", "#      #", "########")
)

// ---- Game model ----
private data class HistoryEntry(
    val pr: Int,
    val pc: Int,
    val boxFrom: IntArray?, // [r,c] of box origin (null if no push)
    val boxTo: IntArray?
)

private class BoardState(
    val rows: Int,
    val cols: Int,
    val walls: Array<BooleanArray>,
    val goals: Array<BooleanArray>,
    val boxes: Array<BooleanArray>,
    var playerR: Int,
    var playerC: Int
)

// Parse an ASCII map (chars: # wall, . goal, $ box, * box-on-goal, @ player, + player-on-goal)
private fun parseMap(map: List<String>): BoardState {
    val r = map.size
    var c = 0
    for (row in map) c = maxOf(c, row.length)
    val w = Array(r) { BooleanArray(c) }
    val g = Array(r) { BooleanArray(c) }
    val b = Array(r) { BooleanArray(c) }
    var pr = 0
    var pc = 0
    for (rr in 0 until r) {
        for (cc in 0 until c) {
            val ch = if (cc < map[rr].length) map[rr][cc] else ' '
            w[rr][cc] = ch == '#'
            g[rr][cc] = ch == '.' || ch == '*' || ch == '+'
            b[rr][cc] = ch == '$' || ch == '*'
            if (ch == '@' || ch == '+') { pr = rr; pc = cc }
        }
    }
    return BoardState(r, c, w, g, b, pr, pc)
}

private data class DiffSpec(
    val base: Int, val wMax: Int, val hMax: Int, val bxBase: Int, val bxStep: Int
)

private fun diffSpec(difficulty: String): DiffSpec = when (difficulty) {
    "easy" -> DiffSpec(5, 7, 7, 2, 3)
    "hard" -> DiffSpec(7, 13, 10, 4, 1)
    else -> DiffSpec(6, 11, 9, 3, 2)
}

// Infinite random level generation — reverse (pull) method, guarantees solvability.
// 내부 장애물(벽)을 넣고 상자 수·꼬임 정도를 레벨에 따라 키워 난이도를 올린다.
// 벽이 있어도 항상 풀 수 있도록: ①벽 먼저 배치 ②벽이 아닌 '연결된 한 영역'만 사용
// ③그 영역 안에서 역방향 당기기로 스크램블(벽 통과 불가) → 정방향 해답 보장.
private fun genLevel(idx: Int, difficulty: String): BoardState {
    val n = idx - LEVELS.size
    val d = diffSpec(difficulty)
    val iw = min(d.base + n / 3, d.wMax)
    val ih = min(d.base + n / 3, d.hMax)
    val cols = iw + 2
    val rows = ih + 2
    val nb = min(d.bxBase + n / d.bxStep, maxOf(d.bxBase, iw * ih / 7))
    val interior = iw * ih
    // 내부 장애물 개수 — 레벨↑ 증가, 단 내부 칸의 18%로 상한(과밀 방지).
    val wallTarget = min(2 + n / 2 + nb, (interior * 18) / 100)
    val dirs = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))

    // 레벨 번호(+난이도)로 난수를 고정 → 같은 레벨은 항상 같은 판.
    // "다시" 버튼이 같은 판을 리셋하고, 레벨이 오르면 새 판이 나온다.
    val rng = Random(idx * 1000003L + difficulty.hashCode().toLong())

    fun keyOf(r: Int, c: Int): Long = r.toLong() * 100000L + c.toLong()

    for (attempt in 0 until 140) {
        // 1) 외벽
        val w = Array(rows) { r -> BooleanArray(cols) { c -> r == 0 || c == 0 || r == rows - 1 || c == cols - 1 } }

        // 2) 내부 장애물 무작위 배치
        val interiorCells = ArrayList<IntArray>()
        for (r in 1 until rows - 1) for (c in 1 until cols - 1) interiorCells.add(intArrayOf(r, c))
        for (i in interiorCells.size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = interiorCells[i]; interiorCells[i] = interiorCells[j]; interiorCells[j] = t
        }
        var placed = 0
        var wi = 0
        while (placed < wallTarget && wi < interiorCells.size) {
            val cell = interiorCells[wi]; wi++
            w[cell[0]][cell[1]] = true
            placed++
        }

        // 3) 벽이 아닌 바닥 중 '가장 큰 연결 영역'만 사용 (고립 칸 제거)
        val floorAll = ArrayList<IntArray>()
        for (r in 1 until rows - 1) for (c in 1 until cols - 1) if (!w[r][c]) floorAll.add(intArrayOf(r, c))
        if (floorAll.isEmpty()) continue
        val seen = HashSet<Long>()
        val stack = ArrayDeque<IntArray>()
        val s0 = floorAll[0]
        stack.addLast(s0); seen.add(keyOf(s0[0], s0[1]))
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            for (dd in dirs) {
                val rr = cur[0] + dd[0]; val cc = cur[1] + dd[1]
                if (rr in 1 until rows - 1 && cc in 1 until cols - 1 && !w[rr][cc]) {
                    if (seen.add(keyOf(rr, cc))) stack.addLast(intArrayOf(rr, cc))
                }
            }
        }
        val floor = floorAll.filter { seen.contains(keyOf(it[0], it[1])) }
        if (floor.size < nb + 4 || floor.size < interior / 3) continue

        // 4) 연결 영역 안에서 상자(=목표) 배치
        val sh = ArrayList(floor)
        for (i in sh.size - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = sh[i]; sh[i] = sh[j]; sh[j] = t
        }
        val g = Array(rows) { BooleanArray(cols) }
        val boxSet = HashSet<Long>()
        for (k in 0 until nb) {
            val cp = sh[k]
            g[cp[0]][cp[1]] = true
            boxSet.add(keyOf(cp[0], cp[1]))
        }
        // 5) 플레이어 시작 — 상자 아닌 바닥
        var pr = -1
        var pc = -1
        var ki = nb
        while (ki < sh.size) {
            val c2 = sh[ki]
            if (!boxSet.contains(keyOf(c2[0], c2[1]))) { pr = c2[0]; pc = c2[1]; break }
            ki++
        }
        if (pr < 0) continue

        // 6) 역방향 당기기로 스크램블 (벽·상자 통과 불가)
        val target = 24 + n * 6 + nb * 12
        var its = 0
        var pulls = 0
        val maxIts = target * 60
        while (pulls < target && its++ < maxIts) {
            val dd = dirs[rng.nextInt(4)]
            val nr = pr + dd[0]
            val nc = pc + dd[1]
            if (nr <= 0 || nc <= 0 || nr >= rows - 1 || nc >= cols - 1) continue
            if (w[nr][nc]) continue
            if (boxSet.contains(keyOf(nr, nc))) continue
            val br = pr - dd[0]
            val bc = pc - dd[1]
            if (boxSet.contains(keyOf(br, bc)) && rng.nextDouble() < 0.85) {
                boxSet.remove(keyOf(br, bc))
                boxSet.add(keyOf(pr, pc))
                pulls++
            }
            pr = nr; pc = nc
        }
        if (boxSet.size != nb) continue
        if (boxSet.contains(keyOf(pr, pc))) continue

        val b = Array(rows) { BooleanArray(cols) }
        var onGoal = 0
        for (kk in boxSet) {
            val r = (kk / 100000L).toInt()
            val c = (kk % 100000L).toInt()
            b[r][c] = true
            if (g[r][c]) onGoal++
        }
        // 거의 풀린 상태(절반 넘게 목표 위) 거부 → 너무 쉬운 판 방지
        if (onGoal > nb / 2) continue
        return BoardState(rows, cols, w, g, b, pr, pc)
    }
    // Fallback (드물게 생성 실패 시 — 상자=목표 4개, 항상 풀림)
    return parseMap(listOf("#######", "#  .  #", "#  \$  #", "#.\$@\$.#", "#  \$  #", "#  .  #", "#######"))
}

// ---- Persistence ----
private const val PREFS = "sokoban"
private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
private fun getBest(ctx: Context, level: Int): Int? {
    val v = prefs(ctx).getInt("best_$level", -1)
    return if (v < 0) null else v
}
private fun setBest(ctx: Context, level: Int, moves: Int) {
    prefs(ctx).edit().putInt("best_$level", moves).apply()
}
private fun getCleared(ctx: Context): Int = prefs(ctx).getInt("cleared", 0)
private fun setCleared(ctx: Context, v: Int) { prefs(ctx).edit().putInt("cleared", v).apply() }
private fun getDiff(ctx: Context): String {
    val d = prefs(ctx).getString("diff", "normal") ?: "normal"
    return if (d == "easy" || d == "normal" || d == "hard") d else "normal"
}
private fun setDiff(ctx: Context, d: String) { prefs(ctx).edit().putString("diff", d).apply() }

// ---- Dark theme palette (일관된 다크 팔레트) ----
private val PAL_BG_TOP = Color(0xFF1A1726)
private val PAL_BG_BOT = Color(0xFF241B33)
private val PAL_PANEL = Color(0xFF2A2440)
private val PAL_PANEL_SOFT = Color(0xFF332B4A)
private val PAL_ACCENT = Color(0xFFFF8FB6)
private val PAL_ACCENT2 = Color(0xFFB39DFF)
private val PAL_TEXT = Color(0xFFEDE7F7)
private val PAL_TEXT_DIM = Color(0xFF9D92B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                SokobanGame()
            }
        }
    }
}

private const val STATE_MENU = 0
private const val STATE_PLAYING = 1
private const val STATE_WON = 2

@Composable
private fun SokobanGame() {
    val ctx = LocalContext.current

    var level by remember { mutableStateOf(0) }
    var gameState by remember { mutableStateOf(STATE_MENU) }
    var difficulty by remember { mutableStateOf(getDiff(ctx)) }

    // board holder (mutated in place; bump version to trigger recompose/redraw)
    var board by remember { mutableStateOf(parseMap(LEVELS[0])) }
    var version by remember { mutableStateOf(0) }

    var moves by remember { mutableStateOf(0) }
    var pushes by remember { mutableStateOf(0) }
    val history = remember { ArrayList<HistoryEntry>() }
    var cleared by remember { mutableStateOf(getCleared(ctx)) }
    var newRecord by remember { mutableStateOf(false) }

    // 플레이어 바라보는 방향(0=상,1=하,2=좌,3=우) — 방향 표시 캐릭터용
    var faceDir by remember { mutableStateOf(1) }
    // 목표 위로 막 안착한 상자 칸 — 작은 반짝임 1회 트리거
    var sparkR by remember { mutableStateOf(-1) }
    var sparkC by remember { mutableStateOf(-1) }
    var sparkStart by remember { mutableStateOf(0L) }
    // 애니메이션 시계(ms) — 클리어 파동·반짝임 진행도
    var clockMs by remember { mutableStateOf(0L) }
    // 클리어 연출 시작 시각
    var winStart by remember { mutableStateOf(0L) }

    // 부드러운 프레임 시계: 반짝임 또는 클리어 연출이 살아있는 동안만 돌린다.
    val animActive = (sparkStart > 0L && clockMs - sparkStart < 700L) || gameState == STATE_WON
    LaunchedEffect(animActive, gameState, version) {
        while (true) {
            withFrameMillis { ms ->
                clockMs = ms
            }
            if (!((sparkStart > 0L && clockMs - sparkStart < 700L) || gameState == STATE_WON)) break
        }
    }

    fun loadLevel(idx: Int) {
        board = if (idx < LEVELS.size) parseMap(LEVELS[idx]) else genLevel(idx, difficulty)
        moves = 0
        pushes = 0
        history.clear()
        faceDir = 1
        sparkR = -1; sparkC = -1; sparkStart = 0L
        version++
    }

    fun isWall(b: BoardState, r: Int, c: Int) = r in 0 until b.rows && c in 0 until b.cols && b.walls[r][c]
    fun isBox(b: BoardState, r: Int, c: Int) = r in 0 until b.rows && c in 0 until b.cols && b.boxes[r][c]
    fun inBounds(b: BoardState, r: Int, c: Int) = r in 0 until b.rows && c in 0 until b.cols

    fun checkWin(b: BoardState): Boolean {
        for (r in 0 until b.rows) for (c in 0 until b.cols) {
            if (b.goals[r][c] && !b.boxes[r][c]) return false
            if (b.boxes[r][c] && !b.goals[r][c]) return false
        }
        return true
    }

    fun doWin(b: BoardState) {
        gameState = STATE_WON
        winStart = clockMs
        newRecord = false
        val gen = level >= LEVELS.size
        if (!gen) {
            val prev = getBest(ctx, level)
            if (prev == null || moves < prev) {
                setBest(ctx, level, moves)
                newRecord = true
            }
        }
        cleared = getCleared(ctx) + 1
        setCleared(ctx, cleared)
    }

    fun move(dr: Int, dc: Int) {
        if (gameState != STATE_PLAYING) return
        // 방향 갱신
        faceDir = when {
            dr < 0 -> 0
            dr > 0 -> 1
            dc < 0 -> 2
            else -> 3
        }
        val b = board
        val nr = b.playerR + dr
        val nc = b.playerC + dc
        if (!inBounds(b, nr, nc) || isWall(b, nr, nc)) return
        if (isBox(b, nr, nc)) {
            val br = nr + dr
            val bc = nc + dc
            if (!inBounds(b, br, bc) || isWall(b, br, bc) || isBox(b, br, bc)) return
            history.add(HistoryEntry(b.playerR, b.playerC, intArrayOf(nr, nc), intArrayOf(br, bc)))
            b.boxes[nr][nc] = false
            b.boxes[br][bc] = true
            b.playerR = nr
            b.playerC = nc
            moves++
            pushes++
            // 상자가 목표칸에 새로 안착 → 반짝임
            if (b.goals[br][bc]) {
                sparkR = br; sparkC = bc; sparkStart = clockMs
            }
        } else {
            history.add(HistoryEntry(b.playerR, b.playerC, null, null))
            b.playerR = nr
            b.playerC = nc
            moves++
        }
        version++
        if (checkWin(b)) doWin(b)
    }

    fun undo() {
        if (gameState != STATE_PLAYING || history.isEmpty()) return
        val b = board
        val h = history.removeAt(history.size - 1)
        b.playerR = h.pr
        b.playerC = h.pc
        if (h.boxFrom != null && h.boxTo != null) {
            b.boxes[h.boxTo[0]][h.boxTo[1]] = false
            b.boxes[h.boxFrom[0]][h.boxFrom[1]] = true
            pushes--
        }
        moves--
        version++
    }

    fun startGame() {
        gameState = STATE_PLAYING
        loadLevel(level)
    }

    fun nextLevel() {
        level++
        loadLevel(level)
        gameState = STATE_PLAYING
    }

    val bg = Brush.linearGradient(
        colors = listOf(PAL_BG_TOP, PAL_BG_BOT)
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("📦 박스 옮기기", fontSize = 20.sp, fontWeight = FontWeight.Black, color = PAL_TEXT)
                Text("Aurora Labs", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PAL_TEXT_DIM)
            }

            Spacer(Modifier.height(10.dp))

            // HUD — 깬 판(누적) / 이동 / 밀기
            // (랜덤 생성이라 스테이지별 '최소기록' 비교는 의미가 없어 제거)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatCard("깬 판", cleared.toString(), Modifier.weight(1f), accent = true)
                StatCard("이동", moves.toString(), Modifier.weight(1f))
                StatCard("밀기", pushes.toString(), Modifier.weight(1f))
            }

            Spacer(Modifier.height(10.dp))

            // Board — 항상 정사각 카드 → 스테이지가 바뀌어도 크기·위치가 고정(흔들림 없음)
            val b = board
            val redrawKey = version // read state to subscribe to changes
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(PAL_PANEL)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                BoardCanvas(b, redrawKey, faceDir, clockMs, sparkR, sparkC, sparkStart)
            }

            // 남는 세로 공간 흡수 → 방향키·버튼을 항상 같은 하단 위치에 고정
            Spacer(Modifier.weight(1f))

            // D-pad (하단 고정)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 320.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DirButton("↑", Modifier.fillMaxWidth(0.34f)) { move(-1, 0) }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DirButton("←", Modifier.weight(1f)) { move(0, -1) }
                    DirButton("↓", Modifier.weight(1f)) { move(1, 0) }
                    DirButton("→", Modifier.weight(1f)) { move(0, 1) }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Controls: 다시(같은 판 리셋) / 새 스테이지(새 판)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CtrlButton("⟳ 다시", Modifier.weight(1f)) { loadLevel(level) }
                CtrlButton("↩ 되돌리기", Modifier.weight(1f)) { undo() }
                CtrlButton("새 판 ▸", Modifier.weight(1f)) {
                    level++; loadLevel(level)
                }
            }
        }

        // Overlay (menu / win)
        if (gameState != STATE_PLAYING) {
            GameOverlay(
                gameState = gameState,
                level = level,
                moves = moves,
                pushes = pushes,
                cleared = cleared,
                newRecord = newRecord,
                difficulty = difficulty,
                clockMs = clockMs,
                winStart = winStart,
                onDiff = { d -> difficulty = d; setDiff(ctx, d) },
                onAction = {
                    if (gameState == STATE_WON) nextLevel() else startGame()
                }
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PAL_PANEL)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.Black, color = PAL_TEXT_DIM)
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                fontSize = 17.sp,
                fontWeight = FontWeight.Black,
                color = if (accent) PAL_ACCENT else PAL_TEXT
            )
        }
    }
}

@Composable
private fun DirButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = PAL_PANEL_SOFT,
            contentColor = PAL_ACCENT2
        )
    ) {
        Text(label, fontSize = 22.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun CtrlButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = PAL_PANEL_SOFT,
            contentColor = PAL_TEXT_DIM
        )
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BoardCanvas(
    b: BoardState,
    version: Int,
    faceDir: Int,
    clockMs: Long,
    sparkR: Int,
    sparkC: Int,
    sparkStart: Long
) {
    // version·clockMs가 바뀔 때마다 재구성 → Canvas 재그리기. 정사각 카드를 채우고
    // drawBoard가 셀을 중앙 정렬(레터박스). 방향키 전용 — 터치 이동 없음.
    val key = version
    val tick = clockMs
    Canvas(
        modifier = Modifier.fillMaxSize()
    ) {
        drawBoard(b, size.width, size.height, faceDir, clockMs, sparkR, sparkC, sparkStart)
    }
}

private fun DrawScope.rrectPath(x: Float, y: Float, w: Float, h: Float, r: Float): Path {
    val p = Path()
    val rr = min(r, min(w, h) / 2f)
    p.moveTo(x + rr, y)
    p.lineTo(x + w - rr, y)
    p.quadraticBezierTo(x + w, y, x + w, y + rr)
    p.lineTo(x + w, y + h - rr)
    p.quadraticBezierTo(x + w, y + h, x + w - rr, y + h)
    p.lineTo(x + rr, y + h)
    p.quadraticBezierTo(x, y + h, x, y + h - rr)
    p.lineTo(x, y + rr)
    p.quadraticBezierTo(x, y, x + rr, y)
    p.close()
    return p
}

// 작은 별표(반짝임) — 중심·반지름·각도·색
private fun DrawScope.drawSpark(cx: Float, cy: Float, rad: Float, alpha: Float, sparkColor: Color) {
    if (alpha <= 0f) return
    val col = sparkColor.copy(alpha = alpha)
    val thin = maxOf(1f, rad * 0.22f)
    // 4방향 광선
    drawLine(col, Offset(cx - rad, cy), Offset(cx + rad, cy), strokeWidth = thin, cap = StrokeCap.Round)
    drawLine(col, Offset(cx, cy - rad), Offset(cx, cy + rad), strokeWidth = thin, cap = StrokeCap.Round)
    val dg = rad * 0.6f
    drawLine(col, Offset(cx - dg, cy - dg), Offset(cx + dg, cy + dg), strokeWidth = thin * 0.7f, cap = StrokeCap.Round)
    drawLine(col, Offset(cx - dg, cy + dg), Offset(cx + dg, cy - dg), strokeWidth = thin * 0.7f, cap = StrokeCap.Round)
}

private fun DrawScope.drawBoard(
    b: BoardState,
    w: Float,
    h: Float,
    faceDir: Int,
    clockMs: Long,
    sparkR: Int,
    sparkC: Int,
    sparkStart: Long
) {
    val cell = min(w / b.cols, h / b.rows)
    val offX = (w - cell * b.cols) / 2f
    val offY = (h - cell * b.rows) / 2f

    for (r in 0 until b.rows) {
        for (c in 0 until b.cols) {
            val x = offX + c * cell
            val y = offY + r * cell
            if (b.walls[r][c]) {
                // 벽: 음영 있는 돌블록 (밝은 위 → 어두운 아래 + 안쪽 모서리 하이라이트)
                drawPath(
                    rrectPath(x + 1, y + 1, cell - 2, cell - 2, 6f),
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF6E6090), Color(0xFF463A66)),
                        startY = y, endY = y + cell
                    )
                )
                // 윗면 하이라이트
                drawLine(
                    Color(0x55FFFFFF),
                    Offset(x + cell * 0.18f, y + cell * 0.16f),
                    Offset(x + cell * 0.82f, y + cell * 0.16f),
                    strokeWidth = maxOf(1f, cell * 0.05f),
                    cap = StrokeCap.Round
                )
                // 아래 그림자
                drawLine(
                    Color(0x44000000),
                    Offset(x + cell * 0.16f, y + cell * 0.84f),
                    Offset(x + cell * 0.84f, y + cell * 0.84f),
                    strokeWidth = maxOf(1f, cell * 0.06f),
                    cap = StrokeCap.Round
                )
                continue
            }
            // 바닥: 다크 체커
            drawRect(
                color = if ((r + c) % 2 == 0) Color(0xFF3A3354) else Color(0xFF332D4B),
                topLeft = Offset(x, y),
                size = Size(cell, cell)
            )
            if (b.goals[r][c]) {
                val cx = x + cell / 2
                val cy = y + cell / 2
                // 점선 테두리(작은 점 8개) + 반투명 표식
                val ringR = cell * 0.30f
                val dots = 8
                for (i in 0 until dots) {
                    val a = (i.toFloat() / dots) * (2f * Math.PI).toFloat()
                    val dx = cx + ringR * cos(a)
                    val dy = cy + ringR * sin(a)
                    drawCircle(
                        color = PAL_ACCENT.copy(alpha = 0.85f),
                        radius = maxOf(1.2f, cell * 0.035f),
                        center = Offset(dx, dy)
                    )
                }
                drawCircle(
                    color = PAL_ACCENT.copy(alpha = 0.18f),
                    radius = cell * 0.14f,
                    center = Offset(cx, cy)
                )
            }
        }
    }

    // Boxes — 나무상자 느낌
    for (r in 0 until b.rows) {
        for (c in 0 until b.cols) {
            if (!b.boxes[r][c]) continue
            val bx = offX + c * cell
            val by = offY + r * cell
            val on = b.goals[r][c]
            val pad = cell * 0.12f
            val bw = cell - pad * 2
            val boxPath = rrectPath(bx + pad, by + pad, bw, bw, 7f)
            // 몸체 그라데이션 (완료=초록, 미완=나무)
            drawPath(
                boxPath,
                brush = Brush.verticalGradient(
                    if (on) listOf(Color(0xFF8FE3A8), Color(0xFF4FB877))
                    else listOf(Color(0xFFD9A86A), Color(0xFFB07F45)),
                    startY = by, endY = by + cell
                )
            )
            // 나무결: 대각선 줄무늬 (반투명)
            val grain = if (on) Color(0x33145A2A) else Color(0x33704523)
            val gw = maxOf(1f, cell * 0.025f)
            val steps = 3
            for (i in 1..steps) {
                val t = i.toFloat() / (steps + 1)
                drawLine(
                    grain,
                    Offset(bx + pad + bw * t, by + pad),
                    Offset(bx + pad, by + pad + bw * t),
                    strokeWidth = gw
                )
                drawLine(
                    grain,
                    Offset(bx + pad + bw, by + pad + bw * t),
                    Offset(bx + pad + bw * t, by + pad + bw),
                    strokeWidth = gw
                )
            }
            // 윗 모서리 하이라이트
            drawLine(
                Color(0x66FFFFFF),
                Offset(bx + pad + cell * 0.06f, by + pad + cell * 0.08f),
                Offset(bx + pad + bw - cell * 0.06f, by + pad + cell * 0.08f),
                strokeWidth = maxOf(1f, cell * 0.04f),
                cap = StrokeCap.Round
            )
            // 테두리(나무판 느낌)
            drawPath(
                boxPath,
                color = if (on) Color(0xAA176B38) else Color(0xAA7A4E23),
                style = Stroke(width = maxOf(1.5f, cell * 0.06f))
            )
            if (on) {
                // 완료 강조: 체크 표시
                val check = Path().apply {
                    moveTo(bx + cell * 0.34f, by + cell * 0.52f)
                    lineTo(bx + cell * 0.46f, by + cell * 0.64f)
                    lineTo(bx + cell * 0.68f, by + cell * 0.37f)
                }
                drawPath(
                    check,
                    color = Color(0xFFEAFFF0),
                    style = Stroke(
                        width = maxOf(2f, cell * 0.09f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
            // 안착 직후 반짝임 (해당 칸·700ms)
            if (on && r == sparkR && c == sparkC && sparkStart > 0L) {
                val dt = (clockMs - sparkStart).toFloat()
                if (dt in 0f..700f) {
                    val p = dt / 700f
                    val a = (1f - p)
                    drawSpark(bx + cell * 0.5f, by + cell * 0.5f, cell * (0.25f + p * 0.4f), a, Color(0xFFFFFFFF))
                    drawSpark(bx + cell * 0.78f, by + cell * 0.28f, cell * (0.1f + p * 0.18f), a * 0.8f, Color(0xFFFFF0B0))
                }
            }
        }
    }

    // Player — 방향 표시 캐릭터
    val px = offX + b.playerC * cell + cell / 2
    val py = offY + b.playerR * cell + cell / 2
    // shadow
    drawOval(
        color = Color(0x55000000),
        topLeft = Offset(px - cell * 0.26f, py + cell * 0.18f),
        size = Size(cell * 0.52f, cell * 0.18f)
    )
    // body
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFD9C9FF), Color(0xFF7E63D6)),
            center = Offset(px - cell * 0.08f, py - cell * 0.1f),
            radius = cell * 0.34f
        ),
        radius = cell * 0.3f,
        center = Offset(px, py)
    )
    drawCircle(
        color = Color(0xCC4C3A86),
        radius = cell * 0.3f,
        center = Offset(px, py),
        style = Stroke(width = maxOf(1.5f, cell * 0.04f))
    )
    // 방향 표시: 바라보는 쪽으로 눈 두 개 배치
    val (ex, ey) = when (faceDir) {
        0 -> Pair(0f, -cell * 0.07f)    // up
        1 -> Pair(0f, cell * 0.07f)     // down
        2 -> Pair(-cell * 0.07f, 0f)    // left
        else -> Pair(cell * 0.07f, 0f)  // right
    }
    val eyeOff = cell * 0.09f
    // 좌우로 벌어진 두 눈 (방향축에 수직)
    val perp = if (faceDir <= 1) Pair(eyeOff, 0f) else Pair(0f, eyeOff)
    val eR = maxOf(1.5f, cell * 0.045f)
    drawCircle(Color(0xFF2A2147), eR, Offset(px + ex + perp.first, py + ey + perp.second))
    drawCircle(Color(0xFF2A2147), eR, Offset(px + ex - perp.first, py + ey - perp.second))
    // 방향 화살(작은 삼각형) — 바라보는 쪽 끝
    val tipLen = cell * 0.2f
    val (tdx, tdy) = when (faceDir) {
        0 -> Pair(0f, -1f); 1 -> Pair(0f, 1f); 2 -> Pair(-1f, 0f); else -> Pair(1f, 0f)
    }
    val tip = Path().apply {
        val baseX = px + tdx * cell * 0.22f
        val baseY = py + tdy * cell * 0.22f
        val nx = -tdy; val ny = tdx // 수직
        moveTo(baseX + tdx * tipLen, baseY + tdy * tipLen)
        lineTo(baseX + nx * cell * 0.07f, baseY + ny * cell * 0.07f)
        lineTo(baseX - nx * cell * 0.07f, baseY - ny * cell * 0.07f)
        close()
    }
    drawPath(tip, color = Color(0xFFFFE08A))
}

@Composable
private fun GameOverlay(
    gameState: Int,
    level: Int,
    moves: Int,
    pushes: Int,
    cleared: Int,
    newRecord: Boolean,
    difficulty: String,
    clockMs: Long,
    winStart: Long,
    onDiff: (String) -> Unit,
    onAction: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(PAL_BG_TOP, PAL_BG_BOT))),
        contentAlignment = Alignment.Center
    ) {
        // 클리어 연출: 파동(확장 링) + 체크 — 캔버스 배경
        if (gameState == STATE_WON) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height * 0.36f
                val dt = (clockMs - winStart).coerceAtLeast(0L).toFloat()
                val base = min(size.width, size.height)
                // 세 겹의 파동 링이 시차를 두고 퍼짐
                for (k in 0 until 3) {
                    val ph = ((dt - k * 220f) % 1400f) / 1400f
                    if (ph < 0f) continue
                    val rr = base * (0.08f + ph * 0.55f)
                    val a = (1f - ph) * 0.35f
                    drawCircle(
                        color = PAL_ACCENT.copy(alpha = a),
                        radius = rr,
                        center = Offset(cx, cy),
                        style = Stroke(width = maxOf(2f, base * 0.012f))
                    )
                }
                // 큰 체크 원
                val ringR = base * 0.13f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF8FE3A8), Color(0xFF4FB877)),
                        center = Offset(cx - ringR * 0.3f, cy - ringR * 0.3f),
                        radius = ringR
                    ),
                    radius = ringR,
                    center = Offset(cx, cy)
                )
                val ck = Path().apply {
                    moveTo(cx - ringR * 0.4f, cy + ringR * 0.05f)
                    lineTo(cx - ringR * 0.08f, cy + ringR * 0.42f)
                    lineTo(cx + ringR * 0.5f, cy - ringR * 0.35f)
                }
                drawPath(
                    ck,
                    color = Color(0xFFEAFFF0),
                    style = Stroke(width = maxOf(3f, base * 0.022f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (gameState == STATE_WON) {
                Spacer(Modifier.height(160.dp))
                Text(
                    "✨ 스테이지 클리어!",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    color = PAL_TEXT
                )
                Text(
                    "새 창고가 기다리고 있어요.",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PAL_TEXT_DIM
                )
                Text(
                    "이동 ${moves} · 밀기 ${pushes}" + if (newRecord) " 🏅 신기록!" else "",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = PAL_TEXT
                )
                Text(
                    "🏆 누적 ${cleared}판 클리어",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = PAL_ACCENT
                )
            } else {
                Text(
                    "📦 박스 옮기기",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    color = PAL_TEXT
                )
                Text(
                    "상자를 밀어 모든 목표 칸에 올려놓으세요.\n상자는 밀 수만 있고 당길 수 없어요.",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PAL_TEXT_DIM
                )
                // Difficulty selector for infinite mode
                Text(
                    "무한 모드 난이도",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = PAL_TEXT_DIM
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiffButton("쉬움", difficulty == "easy") { onDiff("easy") }
                    DiffButton("보통", difficulty == "normal") { onDiff("normal") }
                    DiffButton("어려움", difficulty == "hard") { onDiff("hard") }
                }
            }

            Button(
                onClick = onAction,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PAL_ACCENT,
                    contentColor = Color(0xFF2A1B22)
                )
            ) {
                Text(
                    if (gameState == STATE_WON) "새 스테이지 ▸" else "시작하기",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    }
}

@Composable
private fun DiffButton(label: String, on: Boolean, onClick: () -> Unit) {
    if (on) {
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PAL_ACCENT,
                contentColor = Color(0xFF2A1B22)
            )
        ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    } else {
        OutlinedButton(
            onClick = onClick,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = PAL_PANEL_SOFT,
                contentColor = PAL_TEXT_DIM
            )
        ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}
