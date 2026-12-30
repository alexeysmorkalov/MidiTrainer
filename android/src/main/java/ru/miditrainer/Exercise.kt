package ru.miditrainer

import org.json.JSONArray
import org.json.JSONObject

const val MAX_BARS = 64

data class Step(val notes: List<Int>, val beats: Int = 1)

private fun grid(rhythm: String) = when (rhythm) {
    "" -> 1
    "eighth" -> 2
    "triplet", "shuffle" -> 3
    else -> throw IllegalArgumentException("rhythm")
}

// Each part retains its own notation. Time positions use the common grid.
class Part(val hand: String, val steps: List<Step>, val rhythm: String,
           val division: Int, range: IntRange) {
    val units = grid(rhythm)
    val scale = division / units
    val barUnits = 4*division
    fun length(i: Int) = scale * if (rhythm == "shuffle" && i%2 == 0) 2 else steps[i].beats
    val beats = steps.indices.sumOf { length(it) }
    val starts = steps.indices.runningFold(0) { total,i -> total + length(i) }.dropLast(1)
    val targets = starts.filterIndexed { i,_ -> steps[i].notes.isNotEmpty() }

    init {
        require(steps.size <= 12*MAX_BARS && beats in barUnits..MAX_BARS*barUnits && beats%barUnits == 0 && targets.isNotEmpty())
        steps.forEachIndexed { i,step ->
            require(if (units == 1) step.beats in listOf(1,2,4) else step.beats == 1)
            require(starts[i]%barUnits + length(i) <= barUnits)
            require(step.notes.size <= 4 && step.notes == step.notes.distinct().sorted())
            require(step.notes.all { it in range })
        }
    }

    fun at(beat: Int) = steps[starts.indexOfLast { it <= beat }.coerceAtLeast(0)]
    fun json() = JSONArray(steps.map { JSONObject().put("beats",it.beats).put("notes",JSONArray(it.notes)) })
}

data class Exercise(val id: String, val revision: Int, val title: String, val hand: String,
                    val steps: List<Step>, val rhythm: String = "",
                    val leftSteps: List<Step>? = null, val leftRhythm: String = "") {
    val duet = hand == "both"
    val base = if (hand == "left") 48 else 60
    val division = (1..6).first { it%grid(rhythm)==0 && it%grid(leftRhythm)==0 }
    val parts = if (duet) listOf(
        Part("right",steps,rhythm,division,48..84),
        Part("left",requireNotNull(leftSteps),leftRhythm,division,36..67)
    ) else listOf(Part(hand,steps,rhythm,division,base..base+12))
    val barUnits = 4*division
    val beats = parts.first().beats
    val quarters = beats / division
    val bars = quarters / 4
    val starts = parts.first().starts
    val targets = parts.first().targets
    fun length(i: Int) = parts.first().length(i)
    val rhythmLabel = when (rhythm) {
        "eighth" -> "Восьмые"
        "triplet" -> "Триоли"
        "shuffle" -> "Shuffle 2:1"
        else -> ""
    }

    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,47}")) && revision in 1..1000000)
        require(title.isNotBlank() && title.codePointCount(0,title.length) <= 48 && title.none { it.isISOControl() })
        if (duet) {
            require(parts.last().beats == beats)
            require((0 until beats).none { t -> parts.first().at(t).notes.any { it in parts.last().at(t).notes } })
        } else require(hand in listOf("left","right") && leftSteps == null && leftRhythm.isEmpty())
    }

    fun at(beat: Int) = parts.first().at(beat)
    fun activeNotes(beat: Int) = parts.flatMap { it.at(beat).notes }
    fun json() = JSONObject().put("id",id).put("revision",revision).put("title",title).put("hand",hand)
        .put("steps",parts.first().json()).apply {
            if (rhythm.isNotEmpty()) put("rhythm",rhythm)
            if (duet) put("leftSteps",parts.last().json())
            if (leftRhythm.isNotEmpty()) put("leftRhythm",leftRhythm)
        }

    companion object {
        private fun read(steps: JSONArray) = List(steps.length()) { i ->
            val step = steps.getJSONObject(i)
            val notes = step.getJSONArray("notes")
            Step(List(notes.length()) { notes.getInt(it) },step.getInt("beats"))
        }
        fun parse(json: JSONObject) = Exercise(json.getString("id"),json.getInt("revision"),json.getString("title"),
            json.getString("hand"),read(json.getJSONArray("steps")),json.optString("rhythm"),
            if (json.has("leftSteps")) read(json.getJSONArray("leftSteps")) else null,json.optString("leftRhythm"))
    }
}

fun noteName(n: Int) = listOf("До","До♯","Ре","Ре♯","Ми","Фа","Фа♯","Соль","Соль♯","Ля","Ля♯","Си")[n%12]
private val pitchNames = listOf("C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B")
internal fun pitchLabel(midi: Int) = pitchNames[midi % 12] + (midi / 12 - 1)


// Short offline checks for the same grid accepted from the teacher.
val rhythmChecks = listOf("eighth" to "Восьмые", "triplet" to "Триоли", "shuffle" to "Shuffle 2:1")
    .map { (rhythm,label) ->
        val count = if (rhythm=="triplet") 3 else 2
        Exercise("grid-$rhythm",1,"Бас · $label","left",
            List(8*count) { Step(listOf(if (it < 4*count) 48 else 55)) },rhythm)
    }
