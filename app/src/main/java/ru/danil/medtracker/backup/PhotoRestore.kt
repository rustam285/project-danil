package ru.danil.medtracker.backup

import java.io.File
import java.io.IOException

/**
 * Атомарная замена каталога фото при восстановлении (п. 9.9): новые фото сначала
 * пишутся во временный каталог рядом с рабочим, рабочий переименовывается в резервный,
 * временный занимает его место. При ошибке исходный каталог возвращается на место;
 * если и это не удалось, прежние фото остаются только в резервном каталоге `<имя>.old` —
 * он не удаляется, а при следующем вызове возвращается на место рабочего.
 */
internal object PhotoRestore {

    /**
     * [rename] — операция переименования (по умолчанию [File.renameTo]); вынесена параметром,
     * чтобы покрыть тестом путь отката.
     */
    fun replace(
        dir: File,
        photos: Map<String, ByteArray>,
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
    ) {
        val parent = dir.parentFile ?: throw IOException("Нет родительского каталога для $dir")
        parent.mkdirs()
        val tmp = File(parent, dir.name + ".restoring")
        val old = File(parent, dir.name + ".old")
        tmp.deleteRecursively() // остатки прошлой неудачи не должны мешать
        if (!dir.exists() && old.exists()) {
            // прошлый вызов не смог вернуть прежние фото на место — они остались только здесь
            if (!rename(old, dir)) {
                throw IOException("Прежние фото остались в каталоге $old — перенесите его содержимое в $dir вручную")
            }
        }
        old.deleteRecursively() // резервный от прошлого успешного вызова
        if (!tmp.mkdirs()) throw IOException("Не удалось создать временный каталог $tmp")
        try {
            // Пишем новые фото во временный каталог; имена из копии не должны выходить за его пределы
            val tmpPrefix = tmp.canonicalPath + File.separatorChar
            for ((name, bytes) in photos) {
                val target = File(tmp, name)
                if (!target.canonicalPath.startsWith(tmpPrefix)) {
                    throw IOException("Недопустимое имя файла в копии: $name")
                }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            // Рабочий каталог уходит в резервный, временный занимает его место
            if (dir.exists() && !rename(dir, old)) {
                throw IOException("Не удалось освободить прежний каталог фото")
            }
            if (!rename(tmp, dir)) {
                // прежние фото возвращаем на место; не вышло — они остаются в резервном каталоге
                if (old.exists() && !rename(old, dir)) {
                    throw IOException("Прежние фото остались в каталоге $old — перенесите его содержимое в $dir вручную")
                }
                throw IOException("Не удалось заменить каталог фото")
            }
            old.deleteRecursively() // восстановление удалось — резервный больше не нужен
        } finally {
            if (tmp.exists()) tmp.deleteRecursively()
        }
    }
}
