package ru.miditrainer

import org.json.JSONArray
import org.json.JSONObject

data class Step(val notes: List<Int>, val beats: Int = 1)
data class Exercise(val id: String, val revision: Int, val title: String, val hand: String, val steps: List<Step>) {
    val base = if (hand == "left") 48 else 60
    val beats = steps.sumOf { it.beats }
    val starts = steps.runningFold(0) { total, step -> total + step.beats }.dropLast(1)
    val targets = starts.filterIndexed { i,_ -> steps[i].notes.isNotEmpty() }

    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,47}")) && revision in 1..1000000)
        require(title.isNotBlank() && title.codePointCount(0,title.length) <= 48 && title.none { it.isISOControl() })
        require(hand == "left" || hand == "right")
        require(beats in 4..16 && beats % 4 == 0 && targets.isNotEmpty())
        steps.forEachIndexed { i, step ->
            require(step.beats in listOf(1,2,4) && starts[i]%4 + step.beats <= 4)
            require(step.notes.size <= 4 && step.notes == step.notes.distinct().sorted())
            require(step.notes.all { it in base..base+12 })
        }
    }

    fun at(beat: Int) = steps[starts.indexOfLast { it <= beat }.coerceAtLeast(0)]
    fun json() = JSONObject().put("id",id).put("revision",revision).put("title",title).put("hand",hand)
        .put("steps",JSONArray(steps.map { JSONObject().put("beats",it.beats).put("notes",JSONArray(it.notes)) }))

    companion object {
        fun parse(json: JSONObject): Exercise {
            val steps = json.getJSONArray("steps")
            return Exercise(json.getString("id"),json.getInt("revision"),json.getString("title"),
                json.getString("hand"),List(steps.length()) { i ->
                    val step = steps.getJSONObject(i)
                    val notes = step.getJSONArray("notes")
                    Step(List(notes.length()) { notes.getInt(it) },step.getInt("beats"))
                })
        }
    }
}

fun noteName(n: Int) = listOf("До","До♯","Ре","Ре♯","Ми","Фа","Фа♯","Соль","Соль♯","Ля","Ля♯","Си")[n%12]
