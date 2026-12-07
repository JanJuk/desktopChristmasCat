import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.jetbrains.skia.Image as SkiaImage
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.system.exitProcess

// ---------- Настройки (скорости в dp за секунду) ----------
val WALK_SPEED = 70.dp
val RUN_SPEED = 280.dp
val RUN_CHANCE = 2f
val JUMP_CHANCE = 1.5f
val SNEEZE_CHANCE = 0.15f
val SLIDE_AFTER_RUN = 35
val RUN_TIME_MIN = 1.5f
val RUN_TIME_MAX = 4f
val PET_CHANCE = 50

// Праздничный режим
val FESTIVE_SNOW_COUNT = 80
val NORMAL_SNOW_COUNT = 25
val FESTIVE_SPEED_MULT = 0.6f

// Следы
val PRINT_INTERVAL_RUN = 0.12f
val PRINT_INTERVAL_WALK = 0.35f
val PRINT_FADE = 1.2f

// Сердечки
val HEART_COUNT = 4
val HEART_LIFETIME_MIN = 1.0f
val HEART_LIFETIME_MAX = 1.6f
val HEART_SPEED_MIN = 40f
val HEART_SPEED_MAX = 90f

// ---------- Геометрия ----------
val CAT_SIZE = 120.dp
val CAT_X = 20.dp
val CAT_Y = 65.dp
val JUMP_HEIGHT = 70.dp
val WIN_SIZE = 220.dp

enum class CatState(val frames: List<String>, val ms: Long, val loops: Boolean) {
    IDLE((1..10).map { "Idle ($it).png" }, 130, true),
    WALK((1..10).map { "Walk ($it).png" }, 90, true),
    RUN((1..8).map { "Run ($it).png" }, 60, true),
    JUMP((1..8).map { "Jump ($it).png" }, 70, false),
    SLIDE((1..10).map { "Slide ($it).png" }, 55, false),
    HURT((1..10).map { "Hurt ($it).png" }, 50, false),
    PET((1..10).map { "Idle ($it).png" }, 80, true),
    SNEEZE((1..10).map { "Idle ($it).png" }, 60, true),
    LYING(listOf("Dead (10).png"), 500, true),
    SLEEP(listOf("Dead (10).png"), 600, true)
}

class Sprites {
    val map: Map<CatState, List<ImageBitmap>> =
        CatState.entries.associateWith { s -> s.frames.map { load("cat/$it") } }
    val mirror: Map<CatState, List<ImageBitmap>> =
        CatState.entries.associateWith { s -> s.frames.map { load("cat/$it", true) } }

    private fun load(path: String, mirrored: Boolean = false): ImageBitmap {
        val bytes = Sprites::class.java.classLoader.getResourceAsStream(path)!!.readBytes()
        val src = SkiaImage.makeFromEncoded(bytes)
        if (!mirrored) return src.toComposeImageBitmap()

        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(src.width, src.height)
        val canvas = surface.canvas
        canvas.scale(-1.0f, 1.0f)
        canvas.drawImage(src, -src.width.toFloat(), 0.0f)
        return surface.makeImageSnapshot().toComposeImageBitmap()
    }
}

data class SnowFlake(val x: Float, val y: Float, val speed: Float, val phase: Float, val r: Float)
data class PawPrint(val x: Float, val born: Float)
data class Heart(
    var x: Float, var y: Float,
    val vx: Float, val vy: Float,
    var life: Float, val maxLife: Float,
    val size: Float
)

// Снег падает по всей ширине окна и исчезает у лап кота
fun randomSnowflake(bottom: Float): SnowFlake = SnowFlake(
    x = Random.nextFloat() * WIN_SIZE.value,
    y = Random.nextFloat() * bottom,
    speed = 25f + Random.nextFloat() * 45f,
    phase = Random.nextFloat() * 2f * PI.toFloat(),
    r = 1.2f + Random.nextFloat() * 1.8f
)

// Маленькое сердечко рисуется двумя дугами Безье
fun DrawScope.drawHeart(cx: Float, cy: Float, size: Float, color: Color) {
    val path = Path().apply {
        moveTo(cx, cy + size * 0.35f)
        cubicTo(cx - size, cy - size * 0.45f, cx - size * 0.4f, cy - size, cx, cy - size * 0.35f)
        cubicTo(cx + size * 0.4f, cy - size, cx + size, cy - size * 0.45f, cx, cy + size * 0.35f)
        close()
    }
    drawPath(path, color)
}

fun main() {
    System.setProperty("skiko.renderApi", "SOFTWARE")
    application {
        val screen: Rectangle = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val winState = rememberWindowState(
            size = DpSize(WIN_SIZE, WIN_SIZE),
            position = WindowPosition(40.dp, 0.dp)
        )
        Window(
            onCloseRequest = ::exitApplication,
            title = "Desktop Cat",
            undecorated = true,
            transparent = true,
            alwaysOnTop = true,
            focusable = false,
            resizable = false,
            state = winState
        ) {
            Cat(winState, screen)
        }
    }
}

@Composable
fun Cat(winState: WindowState, screen: Rectangle) {
    val sprites = remember { Sprites() }
    val density = LocalDensity.current

    val workW = with(density) { screen.width.toDp() }
    val workH = with(density) { screen.height.toDp() }

    val groundY: Dp = workH - CAT_Y - CAT_SIZE
    val minX: Dp = -CAT_X
    val maxX: Dp = workW - CAT_X - CAT_SIZE

    var state by remember { mutableStateOf(CatState.IDLE) }
    var frame by remember { mutableIntStateOf(0) }
    var dir by remember { mutableIntStateOf(1) }
    var flip by remember { mutableStateOf(false) }
    var imgY by remember { mutableStateOf(CAT_Y) }
    var imgX by remember { mutableStateOf(CAT_X) }
    var festive by remember { mutableStateOf(true) }

    var animTime by remember { mutableStateOf(0f) }
    var runTime by remember { mutableStateOf(0f) }
    var idleTime by remember { mutableStateOf(0f) }
    var idleWake by remember { mutableStateOf(1f) }
    var printTimer by remember { mutableStateOf(0f) }
    var time by remember { mutableStateOf(0f) }

    val snow = remember { mutableStateListOf<SnowFlake>() }
    val prints = remember { mutableStateListOf<PawPrint>() }
    val hearts = remember { mutableStateListOf<Heart>() }

    val snowBottom = CAT_Y.value + CAT_SIZE.value - 3f

    LaunchedEffect(festive) {
        val n = if (festive) FESTIVE_SNOW_COUNT else NORMAL_SNOW_COUNT
        snow.clear()
        repeat(n) { snow.add(randomSnowflake(snowBottom)) }
    }

    fun spawnHearts() {
        val cx = CAT_X.value + CAT_SIZE.value / 2
        val cy = CAT_Y.value + CAT_SIZE.value * 0.35f
        repeat(HEART_COUNT) {
            val life = Random.nextFloat() * (HEART_LIFETIME_MAX - HEART_LIFETIME_MIN) + HEART_LIFETIME_MIN
            hearts.add(
                Heart(
                    x = cx + (Random.nextFloat() - 0.5f) * 30f,
                    y = cy + (Random.nextFloat() - 0.5f) * 10f,
                    vx = (Random.nextFloat() - 0.5f) * 40f,
                    vy = -(HEART_SPEED_MIN + Random.nextFloat() * (HEART_SPEED_MAX - HEART_SPEED_MIN)),
                    life = life,
                    maxLife = life,
                    size = 4f + Random.nextFloat() * 4f
                )
            )
        }
    }

    fun setState(s: CatState) {
        state = s; animTime = 0f; frame = 0
        if (s == CatState.RUN) runTime = Random.nextFloat() * (RUN_TIME_MAX - RUN_TIME_MIN) + RUN_TIME_MIN
        if (s == CatState.IDLE) idleWake = Random.nextFloat() * 2f + 1f
    }

    LaunchedEffect(Unit) {
        winState.position = WindowPosition(winState.position.x, groundY)
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else (now - last) / 1_000_000_000f
                last = now
                val d = dt.coerceAtMost(0.1f)
                time += d
                animTime += d
                val pace = if (festive) FESTIVE_SPEED_MULT else 1f

                // Снег: падает, слегка виляет, respawn за границами
                for (i in snow.indices) {
                    val f = snow[i]
                    val ny = f.y + f.speed * d * (if (festive) 1.5f else 1f)
                    val nx = f.x + sin(time * 1.5f + f.phase) * 8f * d
                    if (ny > snowBottom || nx < 0f || nx > WIN_SIZE.value) {
                        snow[i] = randomSnowflake(snowBottom)
                    } else {
                        snow[i] = f.copy(x = nx, y = ny)
                    }
                }

                // Следы: стареют и исчезают
                prints.removeAll { time - it.born > PRINT_FADE }

                // Сердечки: летят вверх и тают
                hearts.forEach { p ->
                    p.x += p.vx * d
                    p.y += p.vy * d
                    p.life -= d
                }
                hearts.removeAll { it.life <= 0f }

                when (state) {
                    CatState.IDLE -> {
                        idleTime += d
                        // Взгляд на курсор
                        try {
                            val m = MouseInfo.getPointerInfo()?.location
                            if (m != null) {
                                val mouseDpX = m.x / density.density
                                val catCenter = winState.position.x.value + CAT_X.value + CAT_SIZE.value / 2
                                if (abs(mouseDpX - catCenter) > 150 && Random.nextFloat() < 1.5f * d) {
                                    dir = if (mouseDpX > catCenter) 1 else -1
                                    flip = dir < 0
                                }
                            }
                        } catch (e: Exception) { /* курсор недоступен — не беда */ }

                        if (Random.nextFloat() < SNEEZE_CHANCE * d) {
                            setState(CatState.SNEEZE)
                        } else if (idleTime > idleWake && Random.nextInt(100) < 60) {
                            setState(
                                listOf(CatState.WALK, CatState.WALK, CatState.RUN, CatState.JUMP, CatState.SLEEP).random()
                            )
                        }
                    }

                    CatState.WALK -> {
                        val nextX = winState.position.x + WALK_SPEED * dir * d * pace
                        val atEdge = (dir > 0 && nextX >= maxX) || (dir < 0 && nextX <= minX)
                        if (atEdge) {
                            if (Random.nextInt(100) < 10) setState(CatState.SLIDE)
                            else { dir = -dir; flip = dir < 0 }
                        } else {
                            winState.position = WindowPosition(nextX, groundY)
                            printTimer += d
                            if (printTimer > PRINT_INTERVAL_WALK) {
                                printTimer = 0f
                                prints.add(PawPrint(winState.position.x.value + CAT_X.value + CAT_SIZE.value / 2, time))
                            }
                            when {
                                Random.nextFloat() < RUN_CHANCE * d -> setState(CatState.RUN)
                                Random.nextFloat() < JUMP_CHANCE * d -> setState(CatState.JUMP)
                                Random.nextFloat() < SNEEZE_CHANCE * d -> setState(CatState.SNEEZE)
                            }
                        }
                    }

                    CatState.RUN -> {
                        val nextX = winState.position.x + RUN_SPEED * dir * d * pace
                        if ((dir > 0 && nextX >= maxX) || (dir < 0 && nextX <= minX)) {
                            setState(CatState.SLIDE)
                        } else {
                            winState.position = WindowPosition(nextX, groundY)
                            printTimer += d
                            if (printTimer > PRINT_INTERVAL_RUN) {
                                printTimer = 0f
                                prints.add(PawPrint(winState.position.x.value + CAT_X.value + CAT_SIZE.value / 2, time))
                            }
                            runTime -= d / pace
                            if (runTime <= 0) {
                                if (Random.nextInt(100) < SLIDE_AFTER_RUN) setState(CatState.SLIDE)
                                else setState(CatState.WALK)
                            }
                        }
                    }

                    CatState.JUMP -> {
                        val total = sprites.map[CatState.JUMP]!!.size * CatState.JUMP.ms / 1000f
                        if (animTime >= total) setState(CatState.IDLE)
                    }

                    CatState.SLIDE -> {
                        val n = sprites.map[CatState.SLIDE]!!.size
                        val total = n * CatState.SLIDE.ms / 1000f
                        val t = (animTime / total).coerceAtMost(1f)
                        val nextX = (winState.position.x + RUN_SPEED * dir * (1f - t) * d * 2f * pace)
                            .coerceIn(minX, maxX)
                        winState.position = WindowPosition(nextX, groundY)
                        printTimer += d
                        if (printTimer > PRINT_INTERVAL_RUN) {
                            printTimer = 0f
                            prints.add(PawPrint(winState.position.x.value + CAT_X.value + CAT_SIZE.value / 2, time))
                        }
                        if (t >= 1f) setState(CatState.IDLE)
                    }

                    CatState.HURT -> {
                        val total = sprites.map[CatState.HURT]!!.size * CatState.HURT.ms / 1000f
                        if (animTime >= total) setState(CatState.LYING)
                    }

                    CatState.PET -> {
                        if (animTime >= 0.9f) setState(CatState.IDLE)
                    }

                    CatState.SNEEZE -> {
                        if (animTime >= 0.8f) setState(CatState.IDLE)
                    }

                    CatState.LYING -> {
                        if (animTime >= 1.5f) {
                            dir = -dir; flip = dir < 0
                            setState(CatState.IDLE)
                        }
                    }

                    CatState.SLEEP -> {
                        if (Random.nextFloat() < 0.2f * d) setState(CatState.IDLE)
                    }
                }

                // Кадры анимации по времени
                val frames = sprites.map[state]!!
                frame = if (state.loops) {
                    ((animTime * 1000) / state.ms).toInt() % frames.size
                } else {
                    val total = frames.size * state.ms / 1000f
                    ((animTime / total) * frames.size).toInt().coerceIn(0, frames.size - 1)
                }

                // Дуга прыжка
                imgY = if (state == CatState.JUMP) {
                    val total = sprites.map[CatState.JUMP]!!.size * CatState.JUMP.ms / 1000f
                    val t = (animTime / total).coerceIn(0f, 1f)
                    CAT_Y - (sin(PI * t).toFloat() * JUMP_HEIGHT.value).dp
                } else CAT_Y

                // Чихание — дёргается, PET — подпрыгивает от радости
                imgX = when (state) {
                    CatState.SNEEZE -> CAT_X + (sin(animTime * 40f) * 3f).dp
                    CatState.PET -> CAT_X + (sin(animTime * 20f) * 1.5f).dp
                    else -> CAT_X
                }
                if (state == CatState.PET) {
                    imgY = CAT_Y - (abs(sin(animTime * 12f)) * 6f).dp
                }
            }
        }
    }

    val currentSet = if (flip) sprites.mirror else sprites.map
    val img = currentSet[state]!![frame.coerceAtMost(currentSet[state]!!.size - 1)]
    val winX = winState.position.x.value

    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { festive = !festive },
                    onTap = {
                        if (Random.nextInt(100) < PET_CHANCE) {
                            setState(CatState.PET)
                            spawnHearts()
                        } else {
                            setState(CatState.HURT)
                        }
                    },
                    onLongPress = { exitProcess(0) }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures { change, amount ->
                    change.consume()
                    winState.position = WindowPosition(
                        (winState.position.x + amount.x.toDp()).coerceIn(minX, maxX),
                        groundY
                    )
                }
            }
    ) {
        // Следы (под котом)
        Canvas(Modifier.fillMaxSize()) {
            prints.forEach { p ->
                val localX = p.x - winX
                val age = (time - p.born) / PRINT_FADE
                val alpha = (1f - age).coerceIn(0f, 1f) * 0.5f
                drawCircle(
                    color = Color(0f, 0f, 0f, alpha),
                    radius = 3.dp.toPx(),
                    center = Offset(
                        localX.dp.toPx(),
                        (CAT_Y.value + CAT_SIZE.value - 4.dp.value).dp.toPx()
                    )
                )
            }
        }

        // Кот
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = Modifier
                .size(CAT_SIZE)
                .offset(x = imgX, y = imgY)
        )

        // Сердечки (над котом)
        Canvas(Modifier.fillMaxSize()) {
            hearts.forEach { h ->
                val t = (h.life / h.maxLife).coerceIn(0f, 1f)
                drawHeart(
                    cx = h.x.dp.toPx(),
                    cy = h.y.dp.toPx(),
                    size = h.size.dp.toPx(),
                    color = Color(0xFF, 0x69, 0xB4).copy(alpha = t)
                )
            }
        }

        // Снег (поверх всего)
        Canvas(Modifier.fillMaxSize()) {
            snow.forEach { f ->
                drawCircle(
                    color = Color.White.copy(alpha = 0.75f),
                    radius = f.r.dp.toPx(),
                    center = Offset(f.x.dp.toPx(), f.y.dp.toPx())
                )
            }
        }
    }
}
