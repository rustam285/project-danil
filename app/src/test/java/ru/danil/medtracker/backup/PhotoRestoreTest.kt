package ru.danil.medtracker.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Атомарная замена каталога фото при восстановлении (п. 9.9): новые фото пишутся
 * во временный каталог, рабочий заменяется переименованием, при любой ошибке
 * прежние фото остаются на месте. Имена и содержимое — синтетические.
 */
class PhotoRestoreTest {

    @Test
    fun replace_emptyDir_writesAllFiles_noServiceDirsLeft() {
        val base = Files.createTempDirectory("medtracker_photos").toFile()
        val dir = File(base, "photos")
        try {
            PhotoRestore.replace(
                dir,
                mapOf("a.jpg" to byteArrayOf(1, 2, 3), "b.jpg" to byteArrayOf(9, 8)),
            )
            assertTrue(File(dir, "a.jpg").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
            assertTrue(File(dir, "b.jpg").readBytes().contentEquals(byteArrayOf(9, 8)))
            // временный и резервный каталоги убраны
            assertFalse(File(base, "photos.restoring").exists())
            assertFalse(File(base, "photos.old").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun replace_nonEmptyDir_oldFilesGone_newOnesInPlace() {
        val base = Files.createTempDirectory("medtracker_photos").toFile()
        val dir = File(base, "photos")
        try {
            dir.mkdirs()
            File(dir, "old.jpg").writeBytes(byteArrayOf(7))
            PhotoRestore.replace(dir, mapOf("a.jpg" to byteArrayOf(1, 2, 3)))
            assertFalse("старое фото должно исчезнуть", File(dir, "old.jpg").exists())
            assertTrue(File(dir, "a.jpg").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
            assertFalse(File(base, "photos.restoring").exists())
            assertFalse(File(base, "photos.old").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun replace_invalidName_throws_andKeepsOriginalFiles() {
        val base = Files.createTempDirectory("medtracker_photos").toFile()
        val dir = File(base, "photos")
        try {
            dir.mkdirs()
            File(dir, "keep.jpg").writeBytes(byteArrayOf(5))
            try {
                PhotoRestore.replace(dir, mapOf("../evil.jpg" to byteArrayOf(1)))
                throw AssertionError("ожидали IOException")
            } catch (expected: IOException) {
                // исходные файлы не тронуты, «злых» файлов и временного каталога нет
                assertTrue(File(dir, "keep.jpg").readBytes().contentEquals(byteArrayOf(5)))
                assertFalse(File(base, "evil.jpg").exists())
                assertFalse(File(base, "photos.restoring").exists())
                assertFalse(File(base, "photos.old").exists())
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun replace_rollbackFails_oldKept_andMessagePointsToIt() {
        val base = Files.createTempDirectory("medtracker_photos").toFile()
        val dir = File(base, "photos")
        val old = File(base, "photos.old")
        try {
            dir.mkdirs()
            File(dir, "keep.jpg").writeBytes(byteArrayOf(5))
            // рабочий → резервный получается, а занять место рабочего — нет (и откат тоже)
            val rename: (File, File) -> Boolean = { from, to -> to != dir && from.renameTo(to) }
            try {
                PhotoRestore.replace(dir, mapOf("a.jpg" to byteArrayOf(1)), rename)
                throw AssertionError("ожидали IOException")
            } catch (expected: IOException) {
                assertTrue("сообщение должно указывать, где остались фото: ${expected.message}", expected.message!!.contains(old.path))
            }
            // прежние фото целы в резервном каталоге, временного нет
            assertFalse(dir.exists())
            assertTrue(File(old, "keep.jpg").readBytes().contentEquals(byteArrayOf(5)))
            assertFalse(File(base, "photos.restoring").exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun replace_afterFailedRollback_restoresOldDirOnNextRun() {
        val base = Files.createTempDirectory("medtracker_photos").toFile()
        val dir = File(base, "photos")
        val old = File(base, "photos.old")
        try {
            // состояние после неудачного отката: рабочего каталога нет, фото только в резервном
            old.mkdirs()
            File(old, "keep.jpg").writeBytes(byteArrayOf(5))
            // следующая попытка падает на записи (недопустимое имя) — но прежде возвращает прежние фото на место
            try {
                PhotoRestore.replace(dir, mapOf("../evil.jpg" to byteArrayOf(1)))
                throw AssertionError("ожидали IOException")
            } catch (expected: IOException) {
                // ожидаемо
            }
            assertTrue(dir.isDirectory)
            assertTrue(File(dir, "keep.jpg").readBytes().contentEquals(byteArrayOf(5)))
            assertFalse(old.exists())
            assertFalse(File(base, "photos.restoring").exists())
        } finally {
            base.deleteRecursively()
        }
    }
}
