package com.vlogcam.thumbs

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Everything that touches storage: the autosaved thumbnail, its photo, and the gallery. */
class Store(private val ctx: Context) {
    private val docFile = File(ctx.filesDir, "thumbnail.json")
    private val photoDir = File(ctx.filesDir, "photos").apply { mkdirs() }

    fun load(): Doc {
        val doc = try {
            if (docFile.exists()) Doc.fromJson(docFile.readText()) else Doc()
        } catch (e: Exception) {
            Doc()
        }
        // Photos that no longer belong to the thumbnail were only kept for Undo.
        photoDir.listFiles()?.forEach { if (it.name != doc.background.photo) it.delete() }
        return if (doc.background.fill == Fill.PHOTO && doc.background.photo?.let { photoFile(it).exists() } != true)
            doc.copy(background = doc.background.copy(fill = Fill.GRADIENT, photo = null)) else doc
    }

    fun save(doc: Doc) {
        val tmp = File(ctx.filesDir, "thumbnail.json.tmp")
        tmp.writeText(doc.toJson())
        tmp.renameTo(docFile)
    }

    fun photoFile(name: String) = File(photoDir, name)

    fun loadPhoto(name: String): Bitmap? = BitmapFactory.decodeFile(photoFile(name).path)

    /** Copies a picked picture into the app, right way up and no bigger than needed. */
    fun importPhoto(uri: Uri): String {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = MAX_PHOTO / maxOf(info.size.width, info.size.height).toFloat()
            if (k < 1f) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
        return addPhoto(bmp)
    }

    fun addPhoto(bmp: Bitmap): String {
        val name = "photo_${System.currentTimeMillis()}.jpg"
        photoFile(name).outputStream().use {
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("Could not store the picture")
        }
        return name
    }

    /** Saves to Pictures/Thumbnails as a JPEG that stays under YouTube's 2 MB limit. */
    fun saveToGallery(bmp: Bitmap): Uri {
        val bytes = encode(bmp)
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "thumbnail_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Thumbnails")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("The gallery refused the file")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("The gallery refused the file")).use { it.write(bytes) }
            cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        return uri
    }

    companion object {
        const val MAX_PHOTO = 2560f
        const val MAX_BYTES = 2_000_000

        fun encode(bmp: Bitmap): ByteArray {
            var quality = 96
            while (true) {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= MAX_BYTES || quality <= 50) return out.toByteArray()
                quality -= 6
            }
        }
    }
}

/** The bundled fonts plus any the user imported. */
class Fonts(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "fonts").apply { mkdirs() }
    private val cache = HashMap<String, Typeface>()

    val bundled = linkedMapOf(
        "Anton" to "Anton", "BebasNeue" to "Bebas Neue", "Bangers" to "Bangers",
        "LuckiestGuy" to "Luckiest Guy", "ArchivoBlack" to "Archivo Black", "LilitaOne" to "Lilita One",
        "TitanOne" to "Titan One", "Poppins" to "Poppins", "RussoOne" to "Russo One",
        "BlackOpsOne" to "Black Ops One", "PermanentMarker" to "Permanent Marker", "Pacifico" to "Pacifico",
    )

    fun imported(): List<String> = dir.listFiles()?.map { it.name }?.sorted().orEmpty()

    fun label(id: String) = bundled[id] ?: id.substringBeforeLast('.')

    fun get(id: String): Typeface = cache.getOrPut(id) {
        try {
            if (id in bundled) Typeface.createFromAsset(ctx.assets, "fonts/$id.ttf")
            else Typeface.Builder(File(dir, id)).build() ?: Typeface.DEFAULT_BOLD
        } catch (e: Exception) {
            Typeface.DEFAULT_BOLD
        }
    }

    /** Returns the new font's id, or null if the file is not a usable font. */
    fun import(uri: Uri): String? {
        var name = "font.ttf"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.let { n -> name = n }
        }
        name = name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").trimStart('.').ifEmpty { "font.ttf" }
        val tmp = File(ctx.cacheDir, "font.tmp")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: return null).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!looksLikeFont(tmp) || Typeface.Builder(tmp).build() == null) return null
            tmp.copyTo(File(dir, name), overwrite = true)
        } catch (e: Exception) {
            return null
        } finally {
            tmp.delete()
        }
        cache.remove(name)
        return name
    }

    private fun looksLikeFont(f: File): Boolean {
        val b = ByteArray(4)
        if (f.inputStream().use { it.read(b) } != 4) return false
        val tag = String(b, Charsets.ISO_8859_1)
        return tag in setOf("\u0000\u0001\u0000\u0000", "OTTO", "true", "ttcf")
    }
}
