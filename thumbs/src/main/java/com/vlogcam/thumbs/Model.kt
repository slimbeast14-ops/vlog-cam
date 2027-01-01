package com.vlogcam.thumbs

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/** All positions and sizes are in thumbnail pixels. 1280x720 is the size YouTube asks for. */
const val THUMB_W = 1280
const val THUMB_H = 720

enum class Fill { SOLID, GRADIENT, PHOTO }

data class Background(
    val fill: Fill = Fill.GRADIENT,
    val color1: Int = Color.parseColor("#2F7DE0"),
    val color2: Int = Color.parseColor("#0B1E5B"),
    val angle: Int = 90,
    val photo: String? = null,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val blur: Int = 0,
    val darken: Int = 0,
    val tint: Int = Color.parseColor("#245EDB"),
    val tintStrength: Int = 0,
)

data class TextLayer(
    val id: Int,
    val text: String,
    val font: String = "Anton",
    val size: Float = 170f,
    val x: Float = THUMB_W / 2f,
    val y: Float = THUMB_H / 2f,
    val rotation: Float = 0f,
    val color: Int = Color.WHITE,
    val align: Int = 1, // 0 left, 1 center, 2 right
    val caps: Boolean = true,
    val outline: Int = 10,
    val outlineColor: Int = Color.BLACK,
    val shadow: Boolean = true,
    val shadowColor: Int = Color.BLACK,
    val shadowDistance: Int = 12,
    val shadowAngle: Int = 45,
    val shadowSoftness: Int = 14,
    val shadowOpacity: Int = 70,
) {
    val shown: String get() = if (caps) text.uppercase() else text
}

data class Doc(
    val background: Background = Background(),
    val layers: List<TextLayer> = listOf(TextLayer(id = 1, text = "Your title")),
) {
    fun layer(id: Int?) = layers.firstOrNull { it.id == id }
    fun nextId() = (layers.maxOfOrNull { it.id } ?: 0) + 1

    fun toJson(): String = JSONObject().apply {
        put("background", JSONObject().apply {
            with(background) {
                put("fill", fill.name); put("color1", color1); put("color2", color2); put("angle", angle)
                photo?.let { put("photo", it) }
                put("zoom", zoom.toDouble()); put("panX", panX.toDouble()); put("panY", panY.toDouble())
                put("blur", blur); put("darken", darken); put("tint", tint); put("tintStrength", tintStrength)
            }
        })
        put("layers", JSONArray().apply {
            layers.forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id); put("text", l.text); put("font", l.font)
                    put("size", l.size.toDouble()); put("x", l.x.toDouble()); put("y", l.y.toDouble())
                    put("rotation", l.rotation.toDouble()); put("color", l.color)
                    put("align", l.align); put("caps", l.caps)
                    put("outline", l.outline); put("outlineColor", l.outlineColor)
                    put("shadow", l.shadow); put("shadowColor", l.shadowColor)
                    put("shadowDistance", l.shadowDistance); put("shadowAngle", l.shadowAngle)
                    put("shadowSoftness", l.shadowSoftness); put("shadowOpacity", l.shadowOpacity)
                })
            }
        })
    }.toString()

    companion object {
        fun fromJson(json: String): Doc {
            val root = JSONObject(json)
            val b = root.getJSONObject("background")
            val d = Background()
            val bg = Background(
                fill = Fill.valueOf(b.getString("fill")),
                color1 = b.optInt("color1", d.color1), color2 = b.optInt("color2", d.color2),
                angle = b.optInt("angle", d.angle),
                photo = if (b.has("photo")) b.getString("photo") else null,
                zoom = b.optDouble("zoom", 1.0).toFloat(),
                panX = b.optDouble("panX", 0.0).toFloat(), panY = b.optDouble("panY", 0.0).toFloat(),
                blur = b.optInt("blur"), darken = b.optInt("darken"),
                tint = b.optInt("tint", d.tint), tintStrength = b.optInt("tintStrength"),
            )
            val arr = root.getJSONArray("layers")
            val layers = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val t = TextLayer(o.getInt("id"), o.getString("text"))
                TextLayer(
                    id = t.id, text = t.text, font = o.optString("font", t.font),
                    size = o.optDouble("size", t.size.toDouble()).toFloat(),
                    x = o.optDouble("x", t.x.toDouble()).toFloat(),
                    y = o.optDouble("y", t.y.toDouble()).toFloat(),
                    rotation = o.optDouble("rotation", 0.0).toFloat(),
                    color = o.optInt("color", t.color), align = o.optInt("align", t.align),
                    caps = o.optBoolean("caps", t.caps),
                    outline = o.optInt("outline", t.outline), outlineColor = o.optInt("outlineColor", t.outlineColor),
                    shadow = o.optBoolean("shadow", t.shadow), shadowColor = o.optInt("shadowColor", t.shadowColor),
                    shadowDistance = o.optInt("shadowDistance", t.shadowDistance),
                    shadowAngle = o.optInt("shadowAngle", t.shadowAngle),
                    shadowSoftness = o.optInt("shadowSoftness", t.shadowSoftness),
                    shadowOpacity = o.optInt("shadowOpacity", t.shadowOpacity),
                )
            }
            return Doc(bg, layers)
        }
    }
}

/**
 * Undo history. Changes that share a key (one slider drag, one typing session) count as
 * a single step until [seal] is called.
 */
class History(start: Doc) {
    var doc: Doc = start
        private set
    private val undo = ArrayDeque<Doc>()
    private val redo = ArrayDeque<Doc>()
    private var openKey: String? = null

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun edit(key: String?, change: (Doc) -> Doc) {
        val next = change(doc)
        if (next == doc) return
        if (key == null || key != openKey) {
            undo.addLast(doc)
            if (undo.size > 100) undo.removeFirst()
        }
        openKey = key
        redo.clear()
        doc = next
    }

    fun seal() { openKey = null }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo.addLast(doc); doc = prev; seal()
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(doc); doc = next; seal()
    }
}
