package com.braviafamily.tv

import androidx.sqlite.db.SupportSQLiteDatabase
import com.braviafamily.tv.data.db.MIGRATION_1_2
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

// Run the production Room migration against real SQLite with both exported schemas.
class MigrationTest {
    private val tables = listOf("Entry", "Watch", "Curation", "Movie")

    private fun Connection.create(version: Int) {
        val schema = File("schemas/com.braviafamily.tv.data.db.FamilyDatabase/$version.json")
        val db = JsonParser.parseString(schema.readText()).asJsonObject["database"].asJsonObject
        assertEquals(version, db["version"].asInt)
        for (entity in db.getAsJsonArray("entities")) {
            val row = entity.asJsonObject
            val sql = row["createSql"].asString.replace("\${TABLE_NAME}", row["tableName"].asString)
            createStatement().use { it.execute(sql) }
        }
    }

    private fun Connection.rows(sql: String) = createStatement().use { statement ->
        statement.executeQuery(sql).use { rs ->
            buildList {
                while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getString(it) })
            }
        }
    }

    @Test fun versionOneToTwoPreservesEveryRowAndMatchesFreshInstall() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.create(1)
            db.createStatement().use {
                it.execute("INSERT INTO Entry VALUES ('opera','a','root','test.mp4',0,'cover',9000),('cinema','a','other','test.mkv',0,'',42)")
                it.execute("INSERT INTO Watch VALUES ('a',22,9000,77,0),('b',100,100,99,1)")
                it.execute("INSERT INTO Curation VALUES ('a','自定名称',1,0),('b','隐藏项',0,1)")
                it.execute("INSERT INTO Movie VALUES ('title','p','b','text','2026','8')")
            }
            fun read() = tables.associateWith { db.rows("SELECT * FROM `$it` ORDER BY rowid") }
            val before = read()
            val type = SupportSQLiteDatabase::class.java
            val adapter = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                check(method.name == "execSQL" && args.size == 1)
                db.createStatement().use { it.execute(args.first() as String) }
                null
            } as SupportSQLiteDatabase
            db.autoCommit = false
            MIGRATION_1_2.migrate(adapter)
            db.commit()
            val migrated = read()
            DriverManager.getConnection("jdbc:sqlite::memory:").use { fresh ->
                fresh.create(2)
                for (table in tables) {
                    val columns = "PRAGMA table_info(`$table`)"
                    assertEquals(fresh.rows(columns), db.rows(columns))
                    val old = before.getValue(table)
                    val expected = if (table == "Entry") old.map { it + listOf("0", "0") } else old
                    assertEquals(expected, migrated.getValue(table))
                }
            }
            assertEquals("ok", db.rows("PRAGMA integrity_check").single().single())
        }
    }
}
