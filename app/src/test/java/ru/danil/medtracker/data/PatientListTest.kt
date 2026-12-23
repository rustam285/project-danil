package ru.danil.medtracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.danil.medtracker.data.db.Drug
import ru.danil.medtracker.data.db.Issue
import ru.danil.medtracker.data.db.Norm
import ru.danil.medtracker.data.db.Patient
import ru.danil.medtracker.data.db.Prescription
import ru.danil.medtracker.util.Dates
import java.time.LocalDate

/**
 * Список «Пациенты»: резервные назначения не влияют на дату «обеспечен до» —
 * ни в бейдже, ни в сортировке (Ф1.4.1-1/2, ТЗ 1.4.1 §3).
 * Данные вымышленные (Приложение Б ТЗ).
 */
class PatientListTest {

    private val today: LocalDate = LocalDate.of(2026, 11, 1)

    private fun patient(id: Long = 1) =
        Patient(id = id, fio = "Тестов Тест Тестович", birthDate = 0, address = "")
    private fun drug(id: Long, name: String) = Drug(id = id, name = name, unit = "штука", piecesPerPack = 1)
    /** Норма 1 шт/день (или «без расчёта срока»), действует заведомо раньше любой выдачи в тестах. */
    private fun norm(pid: Long, noCalc: Boolean = false) = Norm(
        prescriptionId = pid,
        validFrom = Dates.toEpochDay(today.minusYears(2)),
        pieceKind = "PER_DAY",
        pieceAmount = 1,
        noCalc = noCalc,
    )
    /** Выдача pieces шт в день date; при 1 шт/день запас действует до date + pieces. */
    private fun issue(pid: Long, date: LocalDate, pieces: Int) = Issue(
        prescriptionId = pid,
        date = Dates.toEpochDay(date),
        enteredPieces = pieces,
        piecesPerPackAtIssue = 1,
        totalPieces = pieces,
    )
    /** Назначение id пациенту 1 на препарат drugId; reserve = true — резервная схема. */
    private fun prescr(id: Long, drugId: Long, reserve: Boolean = false) =
        Prescription(id = id, patientId = 1, drugId = drugId, isReserve = reserve)

    private fun build(
        prescriptions: List<Prescription>,
        norms: List<Norm>,
        issues: List<Issue>,
    ) = PatientList.build(
        patients = listOf(patient()),
        prescriptions = prescriptions,
        norms = norms,
        issues = issues,
        drugs = listOf(drug(1, "Тест-препарат"), drug(2, "Резервный препарат"), drug(3, "Второй препарат")),
        today = today,
    )

    // §3.1 — резерв не влияет на дату
    @Test
    fun reserveDate_doesNotAffectRegularDate() {
        // обычное: обеспечен до 01.11.2026; резервное: было обеспечено до 01.08.2025 (давно истекло)
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(2, 2, reserve = true)),
            norms = listOf(norm(1), norm(2)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(2, LocalDate.of(2025, 7, 27), 5)),
        ).single()
        assertEquals(LocalDate.of(2026, 11, 1), item.nearestUntil)
        assertFalse(item.reserveOnly || item.noIssues || item.unlimitedOnly || item.noPrescriptions)
    }

    // §3.2 — только резервная схема, выдачи есть
    @Test
    fun onlyReserve_withIssues_reserveOnlyWithoutDate() {
        val item = build(
            prescriptions = listOf(prescr(2, 2, reserve = true)),
            norms = listOf(norm(2)),
            issues = listOf(issue(2, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.reserveOnly)
        assertNull(item.nearestUntil)
        assertFalse(item.noIssues || item.unlimitedOnly || item.noPrescriptions)
    }

    // §3.3 — резервная схема без выдач
    @Test
    fun onlyReserve_withoutIssues_noIssues() {
        val item = build(
            prescriptions = listOf(prescr(2, 2, reserve = true)),
            norms = listOf(norm(2)),
            issues = emptyList(),
        ).single()
        assertTrue(item.noIssues)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.unlimitedOnly || item.noPrescriptions)
    }

    // §3.4 — резерв с выдачами + обычное без выдач: дату резерва не показываем
    @Test
    fun reserveWithIssues_plusRegularWithoutIssues_noIssues() {
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(2, 2, reserve = true)),
            norms = listOf(norm(1), norm(2)),
            issues = listOf(issue(2, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.noIssues)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.unlimitedOnly || item.noPrescriptions)
    }

    // §3.5 — «без расчёта срока» (регресс)
    @Test
    fun noCalcRegular_noIssues() {
        val item = build(
            prescriptions = listOf(prescr(1, 1)),
            norms = listOf(norm(1, noCalc = true)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.noIssues)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.unlimitedOnly || item.noPrescriptions)
    }

    @Test
    fun noCalcRegular_plusReserveWithIssues_notReserveOnly() {
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(2, 2, reserve = true)),
            norms = listOf(norm(1, noCalc = true), norm(2)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(2, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.noIssues)
        assertFalse(item.reserveOnly)
        assertNull(item.nearestUntil)
    }

    @Test
    fun onlyReserveNoCalc_withIssues_reserveOnly() {
        val item = build(
            prescriptions = listOf(prescr(2, 2, reserve = true)),
            norms = listOf(norm(2, noCalc = true)),
            issues = listOf(issue(2, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.reserveOnly)
        assertNull(item.nearestUntil)
        assertFalse(item.noIssues || item.unlimitedOnly)
    }

    // §3.6 — «запас > 5 лет» (регресс)
    @Test
    fun bigStock_unlimitedOnly() {
        val item = build(
            prescriptions = listOf(prescr(1, 1)),
            norms = listOf(norm(1)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10_000)),
        ).single()
        assertTrue(item.unlimitedOnly)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.noIssues || item.noPrescriptions)
    }

    @Test
    fun regularUnlimited_plusExpiredReserve_unlimitedOnly() {
        // до исправления такая строка показывала бы красную дату резерва 01.08.2025
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(2, 2, reserve = true)),
            norms = listOf(norm(1), norm(2)),
            issues = listOf(
                issue(1, LocalDate.of(2026, 10, 22), 10_000),
                issue(2, LocalDate.of(2025, 7, 27), 5),
            ),
        ).single()
        assertTrue(item.unlimitedOnly)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.noIssues)
    }

    // §3.7 — нет назначений (регресс)
    @Test
    fun noPrescriptions() {
        val item = build(prescriptions = emptyList(), norms = emptyList(), issues = emptyList()).single()
        assertTrue(item.noPrescriptions)
        assertNull(item.nearestUntil)
        assertFalse(item.reserveOnly || item.noIssues || item.unlimitedOnly)
    }

    // §3.8 — архивный пациент не входит в список: build возвращает строку на каждого
    // переданного пациента и не трогает чужие назначения (источник — observeActive())
    @Test
    fun archivedPatient_notInList_contract() {
        val items = PatientList.build(
            patients = listOf(patient()),
            prescriptions = listOf(prescr(1, 1), Prescription(id = 9, patientId = 99, drugId = 1)),
            norms = listOf(norm(1), norm(9)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(9, LocalDate.of(2026, 10, 22), 10)),
            drugs = listOf(drug(1, "Тест-препарат"), drug(2, "Резервный препарат"), drug(3, "Второй препарат")),
            today = today,
        )
        assertEquals(1, items.size)
        assertEquals(1L, items.single().patient.id)
        assertEquals(LocalDate.of(2026, 11, 1), items.single().nearestUntil)
    }

    // ближайшая из дат по обычным назначениям
    @Test
    fun severalRegularDates_nearestWins() {
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(3, 3)),
            norms = listOf(norm(1), norm(3)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(3, LocalDate.of(2026, 9, 1), 30)),
        ).single()
        assertEquals(LocalDate.of(2026, 10, 1), item.nearestUntil)
        assertFalse(item.unlimitedOnly)
    }

    @Test
    fun regularDated_plusRegularUnlimited_dateShown() {
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(3, 3)),
            norms = listOf(norm(1), norm(3)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(3, LocalDate.of(2026, 10, 22), 10_000)),
        ).single()
        assertEquals(LocalDate.of(2026, 11, 1), item.nearestUntil)
        assertFalse(item.unlimitedOnly)
    }

    // резерв без выдач молча игнорируется, дата — по обычному назначению
    @Test
    fun reserveWithoutIssues_plusRegularWithIssues_regularDate() {
        val item = build(
            prescriptions = listOf(prescr(1, 1), prescr(2, 2, reserve = true)),
            norms = listOf(norm(1), norm(2)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertEquals(LocalDate.of(2026, 11, 1), item.nearestUntil)
        assertFalse(item.reserveOnly || item.noIssues || item.unlimitedOnly || item.noPrescriptions)
    }

    // препарата нет в справочнике: даты нет, и резерв не делает пациента «только резервным»
    @Test
    fun regularWithMissingDrug_plusReserveWithIssues_noIssues() {
        val item = build(
            prescriptions = listOf(prescr(4, 99), prescr(2, 2, reserve = true)),
            norms = listOf(norm(4), norm(2)),
            issues = listOf(issue(4, LocalDate.of(2026, 10, 22), 10), issue(2, LocalDate.of(2026, 10, 22), 10)),
        ).single()
        assertTrue(item.noIssues)
        assertFalse(item.reserveOnly)
        assertNull(item.nearestUntil)
    }

    // строки пациентов независимы: назначения одного не влияют на другого
    @Test
    fun severalPatients_rowsAreIndependent() {
        val items = PatientList.build(
            patients = listOf(patient(1), patient(2)),
            prescriptions = listOf(
                prescr(1, 1),
                Prescription(id = 2, patientId = 2, drugId = 2, isReserve = true),
            ),
            norms = listOf(norm(1), norm(2)),
            issues = listOf(issue(1, LocalDate.of(2026, 10, 22), 10), issue(2, LocalDate.of(2026, 10, 22), 10)),
            drugs = listOf(drug(1, "Тест-препарат"), drug(2, "Резервный препарат"), drug(3, "Второй препарат")),
            today = today,
        )
        assertEquals(2, items.size)
        val regular = items.first { it.patient.id == 1L }
        val reserve = items.first { it.patient.id == 2L }
        assertEquals(LocalDate.of(2026, 11, 1), regular.nearestUntil)
        assertFalse(regular.reserveOnly || regular.noIssues)
        assertTrue(reserve.reserveOnly)
        assertNull(reserve.nearestUntil)
    }
}
