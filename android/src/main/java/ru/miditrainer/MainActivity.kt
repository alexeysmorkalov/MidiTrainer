package ru.miditrainer

import android.media.midi.MidiDeviceInfo
import android.os.Bundle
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
import kotlin.math.abs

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
private fun LessonScreen(t: Trainer) {
    var sheet by remember { mutableStateOf("") }
    if (sheet.isNotEmpty()) Settings(t, sheet == "midi") { sheet = "" }
    val config = t.setup
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MidiTrainer", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(t.connection, color = if (t.online) mint else muted, fontSize = 13.sp)
            }
            TextButton(onClick = { sheet = "midi" }, enabled = !t.running) { Text(if (t.useMidi) "● MIDI" else "USB MIDI") }
            TextButton(onClick = { sheet = "link" }, enabled = !t.running) { Text("Урок") }
        }
        Column(Modifier.fillMaxWidth().background(panel,shape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    !t.running -> tasks.getValue(config.task)
                    t.beat < 0 -> "Отсчёт · ${-t.beat}"
                    config.chord(t.beat) -> "Аккорд C"
                    else -> "До · C4"
                }
                Text(title, Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                if (!t.running) TextButton(onClick = {
                    t.configure(config.copy(task = if (config.task == "pulse") "transition" else "pulse"))
                }) { Text("Сменить") }
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(2) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(6) { col ->
                            val i = row*6+col
                            val err = t.result?.offsets?.get(i)
                            val bg = when {
                                t.running && t.beat == i -> mint
                                t.result == null -> ink
                                err == null -> Color(0xFF693947)
                                abs(err) <= 80 -> Color(0xFF175946)
                                else -> Color(0xFF704B21)
                            }
                            val label = when {
                                t.result == null -> if (config.chord(i)) "C" else "C4"
                                err == null -> "×"
                                err > 0 -> "+$err"
                                else -> "$err"
                            }
                            Box(Modifier.weight(1f).height(36.dp).background(bg,RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                Text(label,color = if (bg == mint) ink else Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { t.configure(config.copy(bpm = config.bpm-1)) },
                    enabled = !t.running && config.bpm > 40) { Text("−",fontSize = 22.sp) }
                Text("${config.bpm} BPM",fontWeight = FontWeight.Bold)
                TextButton(onClick = { t.configure(config.copy(bpm = config.bpm+1)) },
                    enabled = !t.running && config.bpm < 140) { Text("+",fontSize = 22.sp) }
                Button(onClick = { if (t.running) t.stop() else t.start() },modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(6.dp)) { Text(if (t.running) "Стоп" else "Начать") }
            }
            Text(when {
                t.summary.isNotEmpty() -> t.summary
                config.task == "pulse" -> "После четырёх щелчков сыграйте 12 раз до (C4)."
                else -> "8 раз C4, затем 4 аккорда C (до, ми, соль)."
            }, color = muted)
            if (t.result != null) Text("Отклонения в мс · − раньше, + позже, × пропуск",fontSize = 13.sp)
        }
        if (!t.useMidi) {
            Keyboard(t)
            Key(Modifier.fillMaxWidth().height(52.dp), "Аккорд C  ·  до + ми + соль",panel,mint) {
                t.press(60,64,67)
            }
        } else {
            Text("USB MIDI · ${t.midi.last.ifEmpty { "Сыграйте до (60)" }}",color = mint)
            Text(if (t.midi.pedal) "Педаль нажата" else "Педаль отпущена")
        }
        if (t.delivery.isNotEmpty()) Text(t.delivery,color = mint)
    }
}

@Composable
private fun Keyboard(t: Trainer) {
    val notes = listOf(60,62,64,65,67,69,71,72)
    val names = listOf("До","Ре","Ми","Фа","Соль","Ля","Си","До")
    BoxWithConstraints(Modifier.fillMaxWidth().height(130.dp)) {
        val width = maxWidth/8
        notes.forEachIndexed { i,n ->
            Key(Modifier.offset(x = width*i).width(width).fillMaxHeight().padding(1.dp),names[i],
                if (n == 60) mint else Color(0xFFE7EEF7), ink) { t.press(n) }
        }
        for (i in listOf(0,1,3,4,5)) {
            Key(Modifier.offset(x = width*(i+0.69f)).width(width*0.62f).height(74.dp),
                "",Color(0xFF080D15), Color.White) { t.press(notes[i]+1) }
        }
    }
}

@Composable
private fun Key(mod: Modifier, name: String, bg: Color, fg: Color, press: () -> Unit) {
    var down by remember { mutableStateOf(false) }
    Box(mod.clip(RoundedCornerShape(7.dp)).background(if (down) Color(0xFFFFBC61) else bg)
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                down = true
                try { press(); tryAwaitRelease() } finally { down = false }
            })
        }.padding(bottom = 8.dp),contentAlignment = Alignment.BottomCenter) {
        Text(name,color = fg,fontWeight = FontWeight.Bold,fontSize = 13.sp)
    }
}

@Composable
private fun Settings(t: Trainer, usb: Boolean, dismiss: () -> Unit) {
    var raw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val midi = t.midi
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (usb) "USB MIDI" else "Связь с преподавателем") },
        confirmButton = { TextButton(onClick = dismiss) { Text("Закрыть") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (usb) {
                    Text(midi.status)
                    midi.devices.forEach { device ->
                        OutlinedButton(onClick = { midi.open(device) }) {
                            Text(device.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "USB №${device.id}")
                        }
                    }
                    Text(midi.last.ifEmpty { "При открытом входе нажмите клавишу на Yamaha." })
                    Button(enabled = midi.canSend,onClick = { midi.testNote() }) { Text("Отправить C4 на Yamaha") }
                    Button(enabled = midi.ready,onClick = { t.useMidi = true; dismiss() }) { Text("Играть по MIDI") }
                    TextButton(onClick = { midi.close(); dismiss() }) { Text("Отключить и вернуться к экрану") }
                } else if (!t.linked) {
                    Text("Вставьте личную ссылку занятия. Планшет будет принимать задания и сообщать темп, упражнение, тип ввода и состояние запуска при открытом приложении.")
                    OutlinedTextField(raw,{ raw = it; error = false },singleLine = true,
                        label = { Text("Ссылка на урок") },visualTransformation = PasswordVisualTransformation())
                    if (error) Text("Проверьте ссылку MidiTrainer целиком.")
                    Button(onClick = { if (t.link(raw)) dismiss() else error = true }) { Text("Принимать задания") }
                } else {
                    Text(t.connection)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = t.sending,onCheckedChange = { t.consent(it) })
                        Text("Отправлять сводки в облачный чат")
                    }
                    Text("Только тип ввода, задание, темп, отклонения и ошибки. На сервере до 2 часов. Ноты остаются на устройстве.")
                    Text("Отключение удалит ссылку и неотправленные сводки с устройства.")
                    OutlinedButton(onClick = { t.unlink(); dismiss() }) { Text("Отключить канал") }
                }
            }
        })
}
