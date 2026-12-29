package ru.miditrainer

import org.json.JSONArray
import org.json.JSONObject

data class Step(val notes: List<Int>, val beats: Int = 1)
data class Exercise(val id: String, val revision: Int, val title: String, val hand: String, val steps: List<Step>, val rhythm: String = "") {
    val base = if (hand == "left") 48 else 60
    // Integer grid units. The metronome still marks quarter notes.
    val division = when (rhythm) {
        "" -> 1
        "eighth" -> 2
        "triplet", "shuffle" -> 3
        else -> throw IllegalArgumentException("rhythm")
    }
    val barUnits = 4*division
    fun length(i: Int) = if (rhythm == "shuffle" && i%2 == 0) 2 else steps[i].beats
    val beats = steps.indices.sumOf { length(it) }
    val starts = steps.indices.runningFold(0) { total, i -> total + length(i) }.dropLast(1)
    val quarters = beats / division
    val rhythmLabel = when (rhythm) {
        "eighth" -> "Восьмые"
        "triplet" -> "Триоли"
        "shuffle" -> "Shuffle 2:1"
        else -> ""
    }
    val targets = starts.filterIndexed { i,_ -> steps[i].notes.isNotEmpty() }

    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,47}")) && revision in 1..1000000)
        require(title.isNotBlank() && title.codePointCount(0,title.length) <= 48 && title.none { it.isISOControl() })
        require(hand == "left" || hand == "right")
        require(beats in barUnits..4*barUnits && beats % barUnits == 0 && targets.isNotEmpty())
        steps.forEachIndexed { i, step ->
            require(if (division == 1) step.beats in listOf(1,2,4) else step.beats == 1)
            require(starts[i]%barUnits + length(i) <= barUnits)
            require(step.notes.size <= 4 && step.notes == step.notes.distinct().sorted())
            require(step.notes.all { it in base..base+12 })
        }
    }

    fun at(beat: Int) = steps[starts.indexOfLast { it <= beat }.coerceAtLeast(0)]
    fun json() = JSONObject().put("id",id).put("revision",revision).put("title",title).put("hand",hand)
        .apply { if (rhythm.isNotEmpty()) put("rhythm",rhythm) }
        .put("steps",JSONArray(steps.map { JSONObject().put("beats",it.beats).put("notes",JSONArray(it.notes)) }))

    companion object {
        fun parse(json: JSONObject): Exercise {
            val steps = json.getJSONArray("steps")
            return Exercise(json.getString("id"),json.getInt("revision"),json.getString("title"),
                json.getString("hand"),List(steps.length()) { i ->
                    val step = steps.getJSONObject(i)
                    val notes = step.getJSONArray("notes")
                    Step(List(notes.length()) { notes.getInt(it) },step.getInt("beats"))
                },json.optString("rhythm"))
        }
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
