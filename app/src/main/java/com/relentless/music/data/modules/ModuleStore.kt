package com.relentless.music.data.modules

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Imported Mochy skin modules (.mochyymodule zips), now-playing only. */
object ModuleStore {
    data class Module(val id: String, val name: String, val dir: File, val manifest: JsonObject)

    private fun root(context: Context) = File(context.filesDir, "modules").apply { mkdirs() }

    fun list(context: Context): List<Module> =
        root(context).listFiles()?.filter { it.isDirectory }?.mapNotNull { load(it) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun load(dir: File): Module? = runCatching {
        val manifest = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        val id = manifest["id"]?.jsonPrimitive?.contentOrNull ?: dir.name
        val name = manifest["name"]?.jsonPrimitive?.contentOrNull ?: id
        Module(id, name, dir, manifest)
    }.getOrNull()

    fun byId(context: Context, id: String): Module? =
        if (id.isBlank()) null else list(context).firstOrNull { it.id == id }

    /** Unzips a picked module; returns it, or null when it is not a skin module. */
    fun import(context: Context, uri: Uri): Module? = runCatching {
        val staging = File(root(context), ".staging-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val target = File(staging, entry.name)
                    // Zip-slip guard: nothing escapes the staging folder.
                    if (target.canonicalPath.startsWith(staging.canonicalPath)) {
                        if (entry.isDirectory) target.mkdirs()
                        else {
                            target.parentFile?.mkdirs()
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
            val module = load(staging) ?: return null
            if (module.manifest["player"] == null) return null
            val dest = File(root(context), module.id.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            dest.deleteRecursively()
            staging.renameTo(dest)
            load(dest)
        } finally {
            staging.deleteRecursively()
        }
    }.getOrNull()

    fun delete(context: Context, id: String) {
        byId(context, id)?.dir?.deleteRecursively()
    }
}
