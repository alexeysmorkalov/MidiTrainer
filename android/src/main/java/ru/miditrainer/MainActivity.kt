package ru.miditrainer

import android.media.midi.MidiDeviceInfo
import android.os.Bundle
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


private val mint = Color(0xFF66E7C3)
private val ink = Color(0xFF101722)
private val panel = Color(0xFF1C2838)
private val muted = Color(0xFFB4C5DA)
private val shape = RoundedCornerShape(14.dp)

class MainActivity : ComponentActivity() {
    private val t by viewModels<Trainer>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = mint, onPrimary = ink, background = ink,
                surface = panel, onSurface = Color.White, onBackground = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = ink) { LessonScreen(t) }
            }
        }
    }
    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        t.resume()
    }
    override fun onPause() {
        t.pause()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }
}

@Composable
private fun StandMenu(t: Trainer) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Вид") }
        DropdownMenu(open,{ open = false }) {
            Hints.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.title) },
                    leadingIcon = { RadioButton(t.hints == option,null) },
                    onClick = { t.display(option,t.keyboard); open = false })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Экранная клавиатура") },
                leadingIcon = { Checkbox(t.keyboard,null) },
                onClick = { t.display(t.hints,!t.keyboard); open = false })
        }
    }
}

@Composable
private fun Tempo(t: Trainer) {
    val bpm = t.current.bpm
    var open by remember(t.running) { mutableStateOf(false) }
    val enabled = !t.running || t.playMode == "bass" && t.pendingBpm == 0
    Box {
        TextButton(enabled = enabled, onClick = { open = true }) { Text("$bpm BPM") }
        DropdownMenu(open && enabled,{ open = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = bpm > 40, onClick = { t.tempo(bpm-1) }) { Text("−",fontSize = 22.sp) }
                Text("$bpm BPM")
                TextButton(enabled = bpm < 140, onClick = { t.tempo(bpm+1) }) { Text("+",fontSize = 22.sp) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LessonScreen(t: Trainer) {
    var sheet by remember { mutableStateOf("") }
    LaunchedEffect(t.running) { if (t.running) sheet = "" }
    if (sheet.isNotEmpty()) Settings(t, sheet == "midi") { sheet = "" }
    val config = t.current
    val score = config.score
    val scroll = rememberScrollState()
    LaunchedEffect(t.running,config.score) { if (!t.running || t.practiceBars > 0) scroll.scrollTo(0) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
        // Keep transport outside the score scroll while playing, even offline.
        if (t.running) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val title = when {
                        t.beat < 0 -> "Отсчёт · ${-t.beat}"
                        t.practiceBars > 0 -> "Метроном"
                        t.playMode == "echo" -> if (t.answering) "Теперь вы" else "Слушайте"
                        else -> "Такт ${t.beat / score.barUnits + 1} · доля ${t.beat / score.division % 4 + 1}"
                    }
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    val status = when {
                        t.looping -> "До остановки · круг ${t.demoPass} · без оценки"
                        t.playMode == "practice" -> "Без оценки · ${t.demoPass}/${t.demoPlays}"
                        t.playMode == "echo" -> "Пара ${t.demoPass}/${t.demoPlays}"
                        t.playMode == "bass" -> "Бас"
                        score.duet && t.demo -> "${t.playingGuide.title} · ${t.demoPass}/${t.demoPlays}"
                        t.demo -> "Образец ${t.demoPass}/${t.demoPlays}"
                        t.useMidi -> "MIDI"
                        else -> "Экран"
                    }
                    Text(status, color = muted, fontSize = 13.sp, maxLines = 1)
                }
                Tempo(t)
                Button(onClick = { t.stop() }) { Text("Стоп") }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(scroll),verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!t.running) {
                FlowRow(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f).widthIn(min = 132.dp)) {
                        val hand = if (score.duet) "Обе руки" else if (score.hand == "right") "Правая" else "Левая"
                        val grid = if (!score.duet && score.division > 1) " · ${score.rhythmLabel}" else ""
                        Text("${score.title} · $hand$grid", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(if (t.online && t.voice.connected && t.drill == null) "ChatGPT на связи" else t.connection, color = if (t.online) mint else muted, fontSize = 13.sp)
                    }
                    StandMenu(t)
                    TextButton(onClick = { sheet = "midi" }, enabled = !t.running) { Text(if (t.useMidi) "● MIDI" else "USB MIDI") }
                    TextButton(onClick = { sheet = "link" }, enabled = !t.running) { Text("Урок") }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (t.drill != null) {
                        TextButton(onClick = { t.focus(null) }) { Text("Целиком") }
                    } else {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { menu = true }) { Text("Сменить") }
                            DropdownMenu(menu,{ menu = false }) {
                                val options = tasks.keys.map { Setup(it,config.bpm) } +
                                    (listOfNotNull(t.sample,t.bass,t.duetCheck,t.blues,t.received) + rhythmChecks).distinct().map { Setup("custom",config.bpm,it) }
                                options.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.score.title) },onClick = {
                                        if (option != config) t.configure(option)
                                        menu = false
                                    })
                                }
                            }
                        }
                    }
                    if (score.duet) {
                        var chooseGuide by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { chooseGuide = true }) { Text("Звук · ${t.chosenGuide.title}") }
                            DropdownMenu(chooseGuide,{ chooseGuide = false }) {
                                Guide.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.title) },
                                        leadingIcon = { RadioButton(option == t.chosenGuide,null) },
                                        onClick = { t.chosenGuide = option; chooseGuide = false })
                                }
                            }
                        }
                    }
                    if (t.drill == null) RangePicker(t,score)
                    TextButton(onClick = { t.start(listen = true) }) { Text("Слушать") }
                    var choosePlays by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { choosePlays = true }) { Text("Повторить") }
                        DropdownMenu(choosePlays,{ choosePlays = false }) {
                            if (!t.pieceMode && score.hand=="left" && t.drill==null) {
                                DropdownMenuItem(text = { Text("Бас до остановки") },onClick = {
                                    choosePlays = false
                                    t.start(listen = true, mode = "bass")
                                })
                            }
                            if (!t.pieceMode) DropdownMenuItem(text = { Text("Послушай — повтори × 3") },onClick = {
                                choosePlays = false
                                t.start(listen = true, repeats = 3, mode = "echo")
                            })
                            DropdownMenuItem(text = { Text("Слушать до остановки") },onClick = {
                                choosePlays = false
                                t.start(listen = true, loop = true)
                            })
                            DropdownMenuItem(text = { Text("Метроном до остановки") },onClick = {
                                choosePlays = false
                                t.start(listen = true, mode = "practice", loop = true)
                            })
                            for (count in 2..MAX_PLAYS) {
                                DropdownMenuItem(text = { Text("Слушать × $count") },onClick = {
                                    choosePlays = false
                                    t.start(listen = true, repeats = count)
                                })
                                DropdownMenuItem(text = { Text("Метроном × $count") },onClick = {
                                    choosePlays = false
                                    t.start(listen = true, repeats = count, mode = "practice")
                                })
                            }
                        }
                    }
                    if (!t.pieceMode && !score.duet && t.midi.canSend) TextButton(onClick = { t.start(true,true) }) { Text("На Yamaha") }
                    Tempo(t)
                    Button(onClick = { t.startLocal() }) { Text("Начать") }
                }
            }
            Column(Modifier.fillMaxWidth().background(panel,shape).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (t.practiceBars == 0) Staff(score, if (t.running) t.beat else null, t.result,t.hints,scroll,t.selection)
                Text(when {
                    t.playMode == "practice" && (t.selection != null || t.looping) -> "Играйте под метроном · без оценки"
                    t.playMode == "practice" -> if (t.beat < 0) "Вступление" else practiceProgress(
                        t.practiceBars.takeIf { it > 0 } ?: (config.score.quarters/4), t.demoPass, t.demoPlays,
                        if (t.practiceBars > 0) t.beat else t.beat/config.score.division)
                    t.playMode == "bass" -> if (t.pendingBpm != 0) "С нового такта · ${t.pendingBpm} BPM" else "Играйте правой рукой под бас · до остановки"
                    t.playMode == "echo" -> if (t.answering) "Играйте под метроном · без оценки" else "Запомните рисунок. Затем ваша очередь."
                    score.duet && !t.pieceMode && t.duetReady && !t.demo && (t.running || t.summary.isEmpty()) ->
                        if (t.running) "Играйте обе партии · оценка MIDI" else "Начать — оценка двух рук по MIDI. Для практики без оценки откройте «Повторить»."
                    score.duet && !t.running && t.summary.isEmpty() -> "Слушать — выбранные партии. Начать — метроном без оценки."
                    score.duet && t.running -> "Обе партии на экране · без оценки"
                    t.summary.isNotEmpty() -> t.summary
                    !t.running && standPractice(t.keyboard,t.useMidi) -> "Пюпитр · метроном без оценки. Для ввода с экрана откройте «Вид»."
                    t.drill != null -> "Один такт после четырёх щелчков · без отправки сводки"
                    config.exercise != null -> "После четырёх щелчков играйте по нотам. Выдерживайте паузы."
                    config.task == "pulse" -> "После четырёх щелчков сыграйте 12 раз до (C4)."
                    else -> "8 раз C4, затем 4 аккорда C (до, ми, соль)."
                }, color = muted)
                t.duetSummary?.let { DuetFeedback(it) }
                t.result?.let { result ->
                    val tip = result.correction(config.score)
                    val part = t.drill
                    Text(tip?.label(part?.bar ?: 0, config.score.division) ?: "Все удары в пределах ±80 мс, без лишних нот.",
                        color = if (tip == null) mint else Color(0xFFFFC77A),fontWeight = FontWeight.Bold)
                    if (part == null && t.comparison.isNotEmpty()) Text(t.comparison,color = mint)
                    Text("мс · − раньше, + позже, × пропуск",fontSize = 13.sp,color = muted)
                    if (part == null && config.score.quarters > 4) {
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Разобрать",color = muted)
                            config.score.targets.map { it/config.score.barUnits }.distinct().forEach { bar ->
                                if (tip != null && tip.beat/config.score.barUnits == bar) {
                                    Button(onClick = { t.focus(bar) }) { Text("Такт ${bar+1}") }
                                } else TextButton(onClick = { t.focus(bar) }) { Text("Такт ${bar+1}") }
                            }
                        }
                    }
                }
            }
            if (t.practiceBars == 0 && !t.useMidi && (t.keyboard || (t.running && !t.demo))) {
                Keyboard(t)
                val chords = if (score.duet) emptyList() else config.score.steps.map { it.notes }.filter { it.size > 1 }.distinct()
                if (chords.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    chords.forEach { notes ->
                        Key(Modifier.width(220.dp).height(50.dp),notes.joinToString(" + ", transform = ::noteName),
                            panel,mint) { t.press(*notes.toIntArray()) }
                    }
                }
            } else if (t.useMidi) {
                Text("USB MIDI · ${t.midi.last.ifEmpty { "Сыграйте до (60)" }}",color = mint)
                Text(if (t.midi.pedal) "Педаль нажата" else "Педаль отпущена")
            }
            if (t.delivery.isNotEmpty()) Text(t.delivery,color = mint)
        }
    }
}

@Composable
private fun Keyboard(t: Trainer) {
    val score = t.current.score
    val notes = remember(score) {
        val span = if (score.duet) 36..84 else score.base..score.base+12
        span.filter { it%12 in listOf(0,2,4,5,7,9,11) }
    }
    val active = if (t.running && t.beat < 0) emptyList() else score.activeNotes(if (t.running) t.beat else 0)
    BoxWithConstraints(Modifier.fillMaxWidth().height(130.dp)) {
        val width = maxWidth/notes.size
        notes.forEachIndexed { i,n ->
            Key(Modifier.offset(x = width*i).width(width).fillMaxHeight().padding(1.dp),if (score.duet) "" else noteName(n),
                if (n in active) mint else Color(0xFFE7EEF7), ink, pitch = if (score.duet && n%12!=0) null else pitchLabel(n)) { t.press(n) }
        }
        for (i in 0 until notes.lastIndex) {
            if (notes[i+1]-notes[i] == 1) continue
            Key(Modifier.offset(x = width*(i+0.69f)).width(width*0.62f).height(74.dp),
                "",if (notes[i]+1 in active) mint else Color(0xFF080D15), Color.White) { t.press(notes[i]+1) }
        }
    }
}

@Composable
private fun Key(mod: Modifier, name: String, bg: Color, fg: Color, pitch: String? = null, press: () -> Unit) {
    val trigger by rememberUpdatedState(press)
    var down by remember { mutableStateOf(false) }
    Box(mod.clip(RoundedCornerShape(7.dp)).background(if (down) Color(0xFFFFBC61) else bg)
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                down = true
                try { trigger(); tryAwaitRelease() } finally { down = false }
            })
        }.padding(bottom = 8.dp),contentAlignment = Alignment.BottomCenter) {
        if (pitch == null) {
            Text(name,color = fg,fontWeight = FontWeight.Bold,fontSize = 13.sp)
        } else {
            // Keep both lines below the black keys, including on narrow screens.
            BoxWithConstraints {
                val size = minOf(18.dp, maxWidth / 3)
                with(LocalDensity.current) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, color = fg, fontWeight = FontWeight.Bold, maxLines = 1,
                            fontSize = size.toSp(), lineHeight = (size + 4.dp).toSp())
                        Text(pitch, color = if (down || bg == mint) Color(0xFF21475B) else Color(0xFF43658C),
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            fontSize = (size * 0.85f).toSp(), lineHeight = (size + 2.dp).toSp())
                    }
                }
            }
        }
    }
}

@Composable
private fun Settings(t: Trainer, usb: Boolean, dismiss: () -> Unit) {
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (usb) "USB MIDI" else "Связь с преподавателем") },
        confirmButton = { TextButton(onClick = dismiss) { Text("Закрыть") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (usb) {
                    MidiDiagnostics(t,dismiss)
                } else if (!t.linked) {
                    Text("Вставьте личную ссылку занятия. Планшет будет принимать задания и сообщать темп, упражнение, тип ввода и состояние запуска при открытом приложении.")
                    OutlinedTextField(raw,{ raw = it; error = false },singleLine = true,
                        label = { Text("Ссылка на урок") },visualTransformation = PasswordVisualTransformation())
                    if (error) Text("Проверьте ссылку MidiTrainer целиком.")
                    Button(onClick = { if (t.link(raw)) dismiss() else error = true }) { Text("Принимать задания") }
                } else {
                    Text(t.connection)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = t.remote,onCheckedChange = { t.allowControl(it) })
                        Text("Разрешить преподавателю запуск и остановку")
                    }
                    if (t.remote) {
                        Text("MidiTrainer Test", fontWeight = FontWeight.Bold)
                        when {
                            t.voice.request.isEmpty() -> {
                                Text("Покажите код только своему ChatGPT. Он даёт доступ к заданиям и управлению на всю сессию.")
                                Button(onClick = { t.voiceAccess(true) }, enabled = t.online && t.drill == null) {
                                    Text("Показать код")
                                }
                            }
                            else -> {
                                when {
                                    !t.online || t.drill != null -> Text("Связь приостановлена")
                                    t.voice.connected -> Text("ChatGPT подключён на всю сессию", color = mint)
                                    t.voice.pin.isEmpty() -> Text("Получаем код…")
                                    else -> {
                                        Text(t.voice.pin, fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
                                        Text("Скажите ChatGPT четыре цифры по одной. Код нужен только при подключении.")
                                    }
                                }
                                OutlinedButton(onClick = { t.voiceAccess(false) }) {
                                    Text(if (t.voice.connected) "Отключить ChatGPT" else "Отменить подключение")
                                }
                            }
                        }
                    }
                    Text("Пока урок открыт, преподаватель может начать отсчёт или включить образец на планшете. В разборе такта управление приостановлено.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = t.sending,onCheckedChange = { t.consent(it) })
                        Text("Отправлять сводки в облачный чат")
                    }
                    Text("Тип ввода, задание, темп, отклонения и ошибки. Для двух рук также сила нажатия по заданным нотам. Лишние клавиши видны только на планшете. Сводки на сервере до 2 часов.")
                    Text("Отключение удалит ссылку и неотправленные сводки с устройства.")
                    OutlinedButton(onClick = { t.unlink(); dismiss() }) { Text("Отключить канал") }
                }
            }
        })
}

@Composable
private fun MidiDiagnostics(t: Trainer, dismiss: () -> Unit) {
    val midi = t.midi
    val clipboard = LocalClipboardManager.current
    var mode by remember { mutableStateOf(MidiMode.SEND) }
    var copied by remember { mutableStateOf(false) }
    Text(midi.status,color = mint)
    if (midi.connecting) {
        Button(onClick = { midi.close("Подключение отменено") }) { Text("Отменить подключение") }
    } else if (midi.ready || midi.canSend) {
        if (midi.canSend) Button(onClick = { midi.testNote() }) { Text("Отправить C4 на Yamaha") }
        if (midi.ready) Button(onClick = { t.useMidi = true; dismiss() }) { Text("Играть по MIDI") }
        if (midi.last.isNotEmpty()) Text(midi.last)
        TextButton(onClick = { midi.close() }) { Text("Отключить MIDI") }
    } else {
        MidiMode.entries.forEach { option ->
            Row(Modifier.fillMaxWidth().clickable { mode = option }.heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(mode == option,null)
                Text(option.label,Modifier.padding(start = 10.dp))
            }
        }
        midi.devices.forEach { device ->
            OutlinedButton(onClick = { midi.open(device,mode) }) {
                Text("Открыть · " + (device.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "USB №${device.id}"))
            }
        }
    }
    if (midi.journal.isNotEmpty()) {
        val scroll = rememberScrollState()
        LaunchedEffect(midi.journal) {
            scroll.scrollTo(scroll.maxValue)
            copied = false
        }
        TextButton(onClick = {
            clipboard.setText(AnnotatedString(midi.journal))
            copied = true
        }) { Text(if (copied) "Скопировано" else "Копировать журнал") }
        Text(midi.journal,Modifier.fillMaxWidth().height(170.dp).background(ink).verticalScroll(scroll).padding(6.dp),
            color = Color.White,fontSize = 12.sp,lineHeight = 16.sp,fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun RangePicker(t: Trainer, score: Exercise) = key(score) {
    var open by remember { mutableStateOf(false) }
    val selected = t.selection
    TextButton(onClick = { open = true }) {
        Text(if (selected == null) "Такты 1–${score.bars}" else "Такты ${selected.first}–${selected.last}")
    }
    if (open) {
        var from by remember { mutableStateOf((selected?.first ?: 1).toString()) }
        var to by remember { mutableStateOf((selected?.last ?: score.bars).toString()) }
        val first = from.toIntOrNull() ?: 0
        val last = to.toIntOrNull() ?: 0
        val numbers = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
        AlertDialog(onDismissRequest = { open = false },title = { Text("Такты 1–${score.bars}") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(from,{ from = it.filter(Char::isDigit).take(2) },Modifier.weight(1f),
                        label = { Text("С такта") },singleLine = true,keyboardOptions = numbers)
                    OutlinedTextField(to,{ to = it.filter(Char::isDigit).take(2) },Modifier.weight(1f),
                        label = { Text("По такт") },singleLine = true,keyboardOptions = numbers)
                }
            },
            confirmButton = {
                Button(enabled = first in 1..last && last <= score.bars,onClick = {
                    t.select(first..last)
                    open = false
                }) { Text("Выбрать") }
            },
            dismissButton = { TextButton(onClick = { t.select(null); open = false }) { Text("Целиком") } })
    }
}

@Composable
private fun DuetFeedback(report: DuetReport) {
    var expanded by remember(report.id) { mutableStateOf(false) }
    for ((name, hand) in listOf("Правая" to report.right, "Левая" to report.left)) {
        Text(name, color = mint, fontWeight = FontWeight.Bold)
        Text(hand.summary())
        if (expanded) {
            Text("− раньше, + позже" + if (hand.goal != null) " · Δ к цели силы" else "", color = muted)
            Text(hand.notes.joinToString("\n") { report.detail(it, hand.goal) })
            if (hand.extras.isNotEmpty()) Text(hand.extras.joinToString("\n") { "Повтор · " + report.detail(it) })
        }
    }
    if (report.unassigned.isNotEmpty()) {
        Text("Лишние ноты без определённой руки · ${report.unassigned.size}", color = muted)
        if (expanded) Text(report.unassigned.joinToString("\n") { report.detail(it) })
    }
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Свернуть" else "Разобрать по нотам")
    }
}
