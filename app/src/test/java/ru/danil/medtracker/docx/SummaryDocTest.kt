package ru.danil.medtracker.docx

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.danil.medtracker.data.db.Drug
import ru.danil.medtracker.data.db.Norm
import ru.danil.medtracker.data.db.Patient
import ru.danil.medtracker.data.db.Prescription
import ru.danil.medtracker.util.Dates
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.zip.ZipInputStream

/**
 * «Сводная потребность» (v1.4.2): колонка «Требуется» печатается с тем же
 * округлением вверх, что используется для «Докупить»; норма «шт в год» делится
 * на длину года периода, а не года записи нормы. Данные вымышленные.
 */
class SummaryDocTest {

    private fun documentXml(bytes: ByteArray): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (e.name == "word/document.xml") {
                    return String(zip.readBytes(), Charsets.UTF_8)
                }
                e = zip.nextEntry
            }
        }
        error("word/document.xml не найден — docx повреждён")
    }

    private fun input(norm: Norm) = SummaryDoc.Input(
        patients = listOf(Patient(id = 1, fio = "Иванов Иван Иванович", birthDate = 0, address = "г. Тест")),
        prescriptions = listOf(Prescription(id = 1, patientId = 1, drugId = 1)),
        drugs = listOf(Drug(id = 1, name = "Тест-препарат", unit = "штука", piecesPerPack = 1)),
        norms = listOf(norm),
        issues = emptyList(),
    )

    @Test
    fun requiredColumn_printsWithCeilingLikeBuyColumn() {
        // 1 шт раз в 2 дня на март 2025 (31 день) = 15,5 шт: усечение дало бы 15,
        // округление вверх — 16, как в «Докупить»
        val norm = Norm(
            prescriptionId = 1,
            validFrom = Dates.toEpochDay(LocalDate.of(2025, 1, 15)),
            pieceKind = "EVERY_X_DAYS",
            pieceAmount = 1,
            everyXDays = 2,
        )
        val xml = documentXml(SummaryDoc.build(input(norm), YearMonth.of(2025, 3)))
        assertTrue(xml.contains("Тест-препарат"))
        assertTrue("«Требуется» и «Докупить» — 16 шт", xml.contains("16 шт"))
        assertFalse("«Требуется» не должен усекаться до 15 шт", xml.contains("15 шт"))
    }

    @Test
    fun perYearNorm_usesPeriodYearLength() {
        // «366 шт в год», запись с 2023 года (365 дн), период — февраль 2024 (29 дн):
        // по году периода 366 × 29 / 366 = 29 ровно; по году записи было бы 29,08 → 30
        val norm = Norm(
            prescriptionId = 1,
            validFrom = Dates.toEpochDay(LocalDate.of(2023, 6, 15)),
            pieceKind = "PER_YEAR",
            pieceAmount = 366,
        )
        val xml = documentXml(SummaryDoc.build(input(norm), YearMonth.of(2024, 2)))
        assertTrue("Потребность по 366 дням високосного года периода", xml.contains("29 шт"))
        assertFalse("Год записи нормы (365 дн) использовать нельзя", xml.contains("30 шт"))
    }
}
