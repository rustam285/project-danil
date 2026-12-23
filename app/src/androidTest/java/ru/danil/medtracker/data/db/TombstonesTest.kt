package ru.danil.medtracker.data.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import ru.danil.medtracker.data.Repo
import ru.danil.medtracker.data.SettingsStore

/**
 * Целостность дельта-копий (п. 9.8 ТЗ): каскадные удаления и удаление записи
 * анализа оставляют tombstones для всех сносимых строк, назначения-сироты старых версий
 * убираются, а bySeriesNumber нормализует номер колонки так же, как Kotlin-часть.
 * Инструментально, по образцу RxIssueFlowTest/MigrationTest. Все данные вымышленные.
 */
@RunWith(AndroidJUnit4::class)
class TombstonesTest {

    /** Свежая БД + Repo (данные засеваются в самих тестах). */
    private fun freshRepo(name: String): Pair<AppDatabase, Repo> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val db = AppDatabase.buildForTest(context, name)
        return db to Repo(db, SettingsStore(context))
    }

    private fun close(db: AppDatabase, name: String) {
        db.close()
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }

    /** Назначение с нормой и выдачей; возвращает id назначения, нормы и выдачи. */
    private suspend fun seedPrescriptionWithNormAndIssue(
        db: AppDatabase,
        patientId: Long,
        drugId: Long,
        t: Long,
    ): Triple<Long, Long, Long> {
        val prescriptionId = db.prescriptionDao().insert(Prescription(patientId = patientId, drugId = drugId, createdAt = t, updatedAt = t))
        val normId = db.normDao().insert(Norm(prescriptionId = prescriptionId, validFrom = 0, pieceKind = "PER_DAY", pieceAmount = 1, createdAt = t, updatedAt = t))
        val issueId = db.issueDao().insert(Issue(prescriptionId = prescriptionId, date = 100, piecesPerPackAtIssue = 50, totalPieces = 50, createdAt = t, updatedAt = t))
        return Triple(prescriptionId, normId, issueId)
    }

    /** Каскад пациента: tombstones для назначений, норм, выдач, рецептов, записей анализов. */
    @Test
    fun deletePatientCascade_writesTombstonesForAllDeletedRows() {
        val (db, repo) = freshRepo("tombstones-patient.db")
        try {
            runBlocking {
                val t = System.currentTimeMillis()
                val patientId = db.patientDao().insert(
                    Patient(fio = "Тестов Тест Тестович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val drugId = db.drugDao().insert(Drug(name = "Тест-препарат", piecesPerPack = 50, updatedAt = t))
                val typeId = db.analysisTypeDao().insert(AnalysisType(name = "Тест-показатель", periodMonths = 1, updatedAt = t))
                val p1 = seedPrescriptionWithNormAndIssue(db, patientId, drugId, t)
                val p2 = seedPrescriptionWithNormAndIssue(db, patientId, drugId, t)
                val rxId = db.rxDao().insert(
                    Rx(patientId = patientId, prescriptionId = p1.first, series = "75464", number = "12-34 56", issueDate = 100, createdAt = t, updatedAt = t),
                )
                val recordId = db.analysisRecordDao().insert(
                    AnalysisRecord(patientId = patientId, typeId = typeId, date = 100, value = 7.4, createdAt = t, updatedAt = t),
                )

                repo.coreDao.deletePatientCascade(
                    repo.patientDao, repo.prescriptionDao, repo.normDao, repo.issueDao, repo.rxDao,
                    repo.analysisRecordDao, patientId,
                )

                val tombstones = db.tombstoneDao().all()
                fun hasTombstone(type: String, id: Long) = tombstones.any { it.entityType == type && it.entityId == id }
                assertTrue(hasTombstone("patient", patientId))
                assertTrue(hasTombstone("prescription", p1.first))
                assertTrue(hasTombstone("prescription", p2.first))
                assertTrue(hasTombstone("norm", p1.second))
                assertTrue(hasTombstone("norm", p2.second))
                assertTrue(hasTombstone("issue", p1.third))
                assertTrue(hasTombstone("issue", p2.third))
                assertTrue(hasTombstone("rx", rxId))
                assertTrue(hasTombstone("analysis_record", recordId))
                // в таблицах строк не осталось
                assertNull(db.patientDao().byId(patientId))
                assertTrue(db.prescriptionDao().all().isEmpty())
                assertTrue(db.normDao().all().isEmpty())
                assertTrue(db.issueDao().all().isEmpty())
                assertTrue(db.rxDao().all().isEmpty())
                assertTrue(db.analysisRecordDao().all().isEmpty())
            }
        } finally {
            close(db, "tombstones-patient.db")
        }
    }

    /** Каскад назначения: tombstones для назначения, его нормы и выдачи. */
    @Test
    fun deletePrescriptionCascade_writesTombstonesForNormAndIssue() {
        val (db, repo) = freshRepo("tombstones-prescription.db")
        try {
            runBlocking {
                val t = System.currentTimeMillis()
                val patientId = db.patientDao().insert(
                    Patient(fio = "Тестов Тест Тестович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val drugId = db.drugDao().insert(Drug(name = "Тест-препарат", piecesPerPack = 50, updatedAt = t))
                val (prescriptionId, normId, issueId) = seedPrescriptionWithNormAndIssue(db, patientId, drugId, t)

                repo.coreDao.deletePrescriptionCascade(repo.prescriptionDao, repo.normDao, repo.issueDao, prescriptionId)

                val tombstones = db.tombstoneDao().all()
                fun hasTombstone(type: String, id: Long) = tombstones.any { it.entityType == type && it.entityId == id }
                assertTrue(hasTombstone("prescription", prescriptionId))
                assertTrue(hasTombstone("norm", normId))
                assertTrue(hasTombstone("issue", issueId))
                assertTrue(db.prescriptionDao().all().isEmpty())
                assertTrue(db.normDao().all().isEmpty())
                assertTrue(db.issueDao().all().isEmpty())
            }
        } finally {
            close(db, "tombstones-prescription.db")
        }
    }

    /** Удаление записи анализа через Repo: tombstone analysis_record, строка удалена. */
    @Test
    fun deleteAnalysisRecord_writesTombstone() {
        val (db, repo) = freshRepo("tombstones-record.db")
        try {
            runBlocking {
                val t = System.currentTimeMillis()
                val patientId = db.patientDao().insert(
                    Patient(fio = "Тестов Тест Тестович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val typeId = db.analysisTypeDao().insert(AnalysisType(name = "Тест-показатель", periodMonths = 1, updatedAt = t))
                val recordId = db.analysisRecordDao().insert(
                    AnalysisRecord(patientId = patientId, typeId = typeId, date = 100, value = 7.4, createdAt = t, updatedAt = t),
                )

                repo.deleteAnalysisRecord(recordId)

                assertNull(db.analysisRecordDao().byId(recordId))
                assertTrue(db.tombstoneDao().all().any { it.entityType == "analysis_record" && it.entityId == recordId })
            }
        } finally {
            close(db, "tombstones-record.db")
        }
    }

    /** Дубль-проверка: номер «12-34 56» в БД находится по нормализованному «123456». */
    @Test
    fun bySeriesNumber_matchesNumberWithHyphensAndSpaces() {
        val (db, _) = freshRepo("tombstones-rxdup.db")
        try {
            runBlocking {
                val t = System.currentTimeMillis()
                val patientId = db.patientDao().insert(
                    Patient(fio = "Тестов Тест Тестович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val rxId = db.rxDao().insert(
                    Rx(patientId = patientId, series = "75464", number = "12-34 56", issueDate = 100, createdAt = t, updatedAt = t),
                )
                db.rxDao().insert(
                    Rx(patientId = patientId, series = "75465", number = "12-34 56", issueDate = 100, createdAt = t, updatedAt = t),
                )

                val found = db.rxDao().bySeriesNumber("75464", "123456")
                assertEquals(1, found.size)
                assertEquals(rxId, found.first().id)
                assertTrue(db.rxDao().bySeriesNumber("99999", "123456").isEmpty())
            }
        } finally {
            close(db, "tombstones-rxdup.db")
        }
    }

    /** Уборка сирот старых версий: назначение без пациента удаляется с tombstones, назначение с пациентом не трогается. */
    @Test
    fun deleteOrphanPrescriptions_removesPrescriptionsWithoutPatient() {
        val (db, repo) = freshRepo("tombstones-orphans.db")
        try {
            runBlocking {
                val t = System.currentTimeMillis()
                val patientId = db.patientDao().insert(
                    Patient(fio = "Тестов Тест Тестович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val drugId = db.drugDao().insert(Drug(name = "Тест-препарат", piecesPerPack = 50, updatedAt = t))
                val kept = seedPrescriptionWithNormAndIssue(db, patientId, drugId, t)
                val gonePatientId = db.patientDao().insert(
                    Patient(fio = "Пациентов Пациент Пациентович", birthDate = 5000, address = "г. Тест", createdAt = t, updatedAt = t),
                )
                val orphan = seedPrescriptionWithNormAndIssue(db, gonePatientId, drugId, t)
                // как было до 1.4.2: пациент удалён, назначение осталось
                db.patientDao().delete(gonePatientId)

                repo.deleteOrphanPrescriptions()

                val tombstones = db.tombstoneDao().all()
                assertTrue(tombstones.any { it.entityType == "prescription" && it.entityId == orphan.first })
                assertTrue(tombstones.any { it.entityType == "norm" && it.entityId == orphan.second })
                assertTrue(tombstones.any { it.entityType == "issue" && it.entityId == orphan.third })
                assertEquals(listOf(kept.first), db.prescriptionDao().all().map { it.id })
                assertEquals(listOf(kept.second), db.normDao().all().map { it.id })
                assertEquals(listOf(kept.third), db.issueDao().all().map { it.id })
            }
        } finally {
            close(db, "tombstones-orphans.db")
        }
    }
}
