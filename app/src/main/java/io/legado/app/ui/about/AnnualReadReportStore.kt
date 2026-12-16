package io.legado.app.ui.about

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import io.legado.app.data.appDb
import java.io.File
import java.time.LocalDate

/** Private local snapshots remain available after December and across app restarts. */
internal class AnnualReadReportStore(context: Context) {
    private val directory = File(context.filesDir, "annual_read_reports")
    private val gson = Gson()

    fun hasReport(year: Int): Boolean {
        if (!file(year).exists()) return false
        return runCatching {
            AtomicFile(file(year)).openRead().bufferedReader().use {
                gson.fromJson(it, AnnualReadReport::class.java)
            }.let {
                it.year == year &&
                    it.monthlyTimes.size == 12 &&
                    it.throughDate == LocalDate.of(year, 12, 31).toEpochDay() &&
                    it.books.all { book -> book.readTime > 0 }
            }
        }.getOrDefault(false)
    }

    fun years(today: LocalDate): List<Int> {
        val saved = directory.listFiles().orEmpty().mapNotNull {
            it.name.removeSuffix(".json").toIntOrNull()
        }
        val recorded = appDb.readStatDao.recordedDates.map { LocalDate.ofEpochDay(it).year }
        val latest = AnnualReadReportPolicy.latestYear(today)
        return (saved + recorded + listOfNotNull(today.year.takeIf { it <= latest }))
            .filter { it in 1..latest }.distinct().sortedDescending()
    }

    fun load(year: Int): AnnualReadReport? {
        if (!file(year).exists()) return null
        return runCatching {
            AtomicFile(file(year)).openRead().bufferedReader().use {
                gson.fromJson(it, AnnualReadReport::class.java)
            }.also {
                require(it.year == year && it.monthlyTimes.size == 12)
                require(it.throughDate == LocalDate.of(year, 12, 31).toEpochDay())
                require(it.books.all { book -> book.readTime > 0 })
                it.dailyTimes?.let { times ->
                    require(times.size == LocalDate.of(year, 1, 1).lengthOfYear())
                    require(times.all { time -> time >= 0 })
                }
            }.let { report ->
                if (report.dailyTimes != null) report else report.copy(
                    dailyTimes = AnnualReadReport.create(
                        year, LocalDate.ofEpochDay(report.throughDate),
                        appDb.readStatDao.getStats(
                            LocalDate.of(year, 1, 1).toEpochDay(), report.throughDate,
                        ),
                    ).dailyTimes,
                )
            }
        }.getOrNull()
    }

    fun generate(year: Int, today: LocalDate): AnnualReadReport {
        require(year in 1..AnnualReadReportPolicy.latestYear(today))
        val end = LocalDate.of(year, 12, 31)
        val report = AnnualReadReport.create(
            year, end, appDb.readStatDao.getStats(
                LocalDate.of(year, 1, 1).toEpochDay(), end.toEpochDay(),
            ),
        )
        save(report)
        return report
    }

    fun save(report: AnnualReadReport) {
        check(directory.isDirectory || directory.mkdirs())
        val target = AtomicFile(file(report.year))
        val output = target.startWrite()
        try {
            output.write(gson.toJson(report).toByteArray(Charsets.UTF_8))
            target.finishWrite(output)
        } catch (e: Exception) {
            target.failWrite(output)
            throw e
        }
    }

    private fun file(year: Int) = File(directory, "$year.json")
}
