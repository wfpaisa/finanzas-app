package app.finanzas.backup

import android.database.sqlite.SQLiteDatabase
import java.io.*
import java.util.zip.ZipFile

object BackupArchive {
    const val LIMIT = 4L * 1024 * 1024 * 1024

    /** Los datos exportados desde la web (ZIP o JSON) se importan; no se restauran. */
    fun isExport(file: File): Boolean = when (file.inputStream().use { it.read() }) {
        '{'.code -> true
        'P'.code -> runCatching { ZipFile(file).use { it.getEntry("finanzas.json") != null } }.getOrDefault(false)
        else -> false
    }

    fun unpack(zip: File, root: File, limit: Long = LIMIT) {
        require(root.mkdir())
        var remaining = limit
        ZipFile(zip).use { archive ->
            require(archive.size() in 1..100000)
            val buffer = ByteArray(65536)
            for (entry in archive.entries()) {
                val name = entry.name
                require(!name.startsWith("/") && '\\' !in name && ':' !in name && ".." !in name.split('/'))
                val dest = File(root, name)
                require(dest.canonicalPath.startsWith(root.canonicalPath + File.separator))
                if (entry.isDirectory) {
                    dest.mkdirs()
                    continue
                }
                require(entry.size in 0..remaining && dest.name !in setOf("data.db-wal", "data.db-shm", "data.db-journal"))
                dest.parentFile!!.mkdirs()
                require(dest.createNewFile())
                archive.getInputStream(entry).use { input ->
                    dest.outputStream().use { out ->
                        val crc = java.util.zip.CRC32()
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            remaining -= count
                            require(remaining >= 0)
                            out.write(buffer, 0, count)
                            crc.update(buffer, 0, count)
                        }
                        require(crc.value == entry.crc)
                    }
                }
            }
        }
        require(File(root, "data.db").isFile)
    }

    fun validate(root: File) {
        SQLiteDatabase.openDatabase(File(root, "data.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA integrity_check", null).use {
                require(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext())
            }
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='users'", null).use {
                require(it.moveToFirst())
            }
        }
    }
}
