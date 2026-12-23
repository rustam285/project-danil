package ru.danil.medtracker.data

import ru.danil.medtracker.calc.CalcService
import ru.danil.medtracker.data.db.Drug
import ru.danil.medtracker.data.db.Issue
import ru.danil.medtracker.data.db.Norm
import ru.danil.medtracker.data.db.Patient
import ru.danil.medtracker.data.db.Prescription
import java.time.LocalDate

/**
 * Построение списка вкладки «Пациенты» (п. 5.1) — чистая функция над снимком БД.
 * Резервные назначения (isReserve, Ф2.3) не участвуют в дате «обеспечен до»:
 * ни в бейдже строки, ни в сортировке (Ф1.4.1-1). Пациент, у которого нет ни одного
 * обычного назначения, получает нейтральную подсказку без даты (Ф1.4.1-2).
 */
object PatientList {

    fun build(
        patients: List<Patient>,
        prescriptions: List<Prescription>,
        norms: List<Norm>,
        issues: List<Issue>,
        drugs: List<Drug>,
        today: LocalDate,
    ): List<PatientListItem> {
        val drugById = drugs.associateBy { it.id }
        val normsByP = norms.groupBy { it.prescriptionId }
        val issuesByP = issues.groupBy { it.prescriptionId }
        return patients.map { p ->
            val active = prescriptions.filter { it.patientId == p.id }
            if (active.isEmpty()) {
                return@map PatientListItem(p, null, false, noPrescriptions = true)
            }
            // обычные назначения с расчётом срока: резерв и noCalc не участвуют
            val supplies = active.filterNot { it.isReserve }.mapNotNull { pr ->
                val drug = drugById[pr.drugId] ?: return@mapNotNull null
                val ns = normsByP[pr.id].orEmpty()
                if (CalcService.isNoCalc(ns, today)) return@mapNotNull null
                val prIssues = issuesByP[pr.id].orEmpty()
                if (prIssues.isEmpty()) return@mapNotNull null // выдач не было
                CalcService.supplyFor(prIssues, ns, drug)
            }
            if (supplies.isEmpty()) {
                // дат нет вовсе; только резервные схемы и хотя бы по одной есть выдачи —
                // отдельная подсказка, дату резерва не показываем (Ф1.4.1-2)
                val onlyReserve = active.all { it.isReserve } &&
                    active.any { issuesByP[it.id].orEmpty().isNotEmpty() }
                if (onlyReserve) return@map PatientListItem(p, null, false, reserveOnly = true)
                // иначе назначения есть, но выдач ещё не было (замечание №5)
                return@map PatientListItem(p, null, false, noIssues = true)
            }
            // null = «запас > 5 лет» (бесконечная дата): выдачи есть, а даты нет
            val dated = supplies.map { it.coveredUntil() }.filterNotNull()
            PatientListItem(
                patient = p,
                nearestUntil = dated.minOrNull(),
                // выдачи есть, дат нет ⇒ все «запас > 5 лет»
                unlimitedOnly = dated.isEmpty(),
            )
        }
    }
}
