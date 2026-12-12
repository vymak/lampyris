package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.extras.ExportCsv.Cell
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.time.LocalDate

class ExportCsvTest {

    @Test
    fun `the header has the 53 columns of Firefly III v6_7_15 in order`() {
        val columns = ExportCsv.TRANSACTION_COLUMNS
        assertEquals(53, columns.size)
        assertEquals(columns.size, columns.toSet().size, "no duplicates")
        assertEquals(listOf("user_id", "group_id", "journal_id"), columns.take(3))
        assertEquals(15, columns.indexOf("date"))
        assertEquals(27, columns.indexOf("notes"))
        assertEquals("sepa_cc", columns[28])
        assertEquals("recurrence_date", columns.last())
        assertEquals(columns.joinToString(",") + "\n", ExportCsv.headerLine())
    }

    @Test
    fun `cells are quoted like fputcsv and text cells are formula-escaped`() {
        val line = ExportCsv.line(
            listOf(
                Cell.Raw("12"),
                Cell.Text("-250.50"),
                Cell.Text("Nákup, Albert"),
                Cell.Text("řekl \"ahoj\""),
                Cell.Text("dva\nřádky"),
                Cell.Text(null),
                Cell.Text("=SUM(A1)"),
                Cell.Text("'citace"),
                Cell.Text("bez"),
                Cell.Raw(""),
                Cell.Text("tab\tuvnitř"),
                Cell.Text("C:\\cesta"),
            ),
        )
        assertEquals(
            "12,'-250.50,\"Nákup, Albert\",\"řekl \"\"ahoj\"\"\",\"dva\nřádky\",,'=SUM(A1),''citace,bez,,\"tab\tuvnitř\",\"C:\\cesta\"\n",
            line,
        )
    }

    @Test
    fun `formula escaping is reversible`() {
        for (value in listOf("-1360.00", "=1+1", "+420", "@x", "'quoted", "plain", "", "'a")) {
            assertEquals(value, ExportCsv.unescapeFormula(ExportCsv.escapeFormula(value)), value)
        }
        assertEquals("'a", ExportCsv.unescapeFormula("'a"), "an apostrophe before an ordinary character stays")
    }

    @Test
    fun `the record reader handles quotes, line breaks inside fields, CRLF and a missing last line end`() {
        val reader = CsvRecordReader(StringReader("a,\"b, c\",\"d \"\"e\"\"\"\r\n1,\"x\ny\",\n\nlast,\"\""))

        val first = reader.next()!!
        assertEquals(listOf("a", "b, c", "d \"e\""), first.fields)
        assertEquals("a,\"b, c\",\"d \"\"e\"\"\"\r\n", first.raw)
        val second = reader.next()!!
        assertEquals(listOf("1", "x\ny", ""), second.fields)
        assertEquals("1,\"x\ny\",\n", second.raw)
        assertEquals(listOf(""), reader.next()!!.fields, "a blank line")
        val last = reader.next()!!
        assertEquals(listOf("last", ""), last.fields)
        assertEquals("last,\"\"", last.raw)
        assertNull(reader.next())
        assertNull(CsvRecordReader(StringReader("")).next())
    }

    @Test
    fun `a record longer than the limit is refused instead of read into memory`() {
        // A quote that is never closed would make the rest of the export one record.
        val unclosed = CsvRecordReader(StringReader("a,b\n1,\"" + "x".repeat(100)), maxRecordChars = 20)
        assertEquals(listOf("a", "b"), unclosed.next()!!.fields)
        assertThrows(FireflyException.Server::class.java) { unclosed.next() }

        val fits = CsvRecordReader(StringReader("a,b\n" + "x".repeat(19) + "\n"), maxRecordChars = 20)
        fits.next()
        assertEquals(listOf("x".repeat(19)), fits.next()!!.fields)
    }

    @Test
    fun `the day filter keeps the header and every record without a date column`() = runBlocking<Unit> {
        val csv = "a,b\n1,2\n3,\"4\n5\"\n"
        val out = ByteArrayOutputStream()
        ExportCsv.copyRowsOfDay(csv.byteInputStream(), out, LocalDate.of(2026, 12, 10))
        assertEquals(csv, out.toString(Charsets.UTF_8))
    }

    @Test
    fun `the day filter keeps only the records of the day`() = runBlocking<Unit> {
        val csv = "id,date,notes\n1,2026-12-10T00:00:00+01:00,\"a\nb\"\n2,2026-12-11T00:00:00+01:00,x\n3,'2026-12-10\n4\n"
        val out = ByteArrayOutputStream()
        ExportCsv.copyRowsOfDay(csv.byteInputStream(), out, LocalDate.of(2026, 12, 10))
        assertEquals("id,date,notes\n1,2026-12-10T00:00:00+01:00,\"a\nb\"\n", out.toString(Charsets.UTF_8))
    }
}
