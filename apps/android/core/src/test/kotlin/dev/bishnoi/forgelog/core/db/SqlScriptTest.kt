package dev.bishnoi.forgelog.core.db

import org.junit.Test
import kotlin.test.assertEquals

/** Kotlin-only: the statement splitter replaces expo-sqlite's multi-statement execAsync. */
class SqlScriptTest {
    @Test
    fun `splits simple statements and ignores empty ones`() {
        assertEquals(listOf("CREATE TABLE a (x)", "INSERT INTO a VALUES (1)"), SqlScript.split("CREATE TABLE a (x);; INSERT INTO a VALUES (1); \n"))
    }

    @Test
    fun `does not split on semicolons in strings, quoted identifiers or comments`() {
        val statements = SqlScript.split("INSERT INTO a VALUES ('x;y'); -- note; here\nSELECT \"a;b\" /* c; d */ FROM t;")
        assertEquals(2, statements.size)
        assertEquals("INSERT INTO a VALUES ('x;y')", statements[0])
        assertEquals(true, statements[1].contains("\"a;b\""))
    }

    @Test
    fun `keeps a trigger body in one statement`() {
        val sql = "CREATE TRIGGER t AFTER INSERT ON a BEGIN UPDATE a SET x = 1; DELETE FROM a WHERE x = 2; END; SELECT 1;"
        val statements = SqlScript.split(sql)
        assertEquals(2, statements.size)
        assertEquals(true, statements[0].endsWith("END"))
    }
}
