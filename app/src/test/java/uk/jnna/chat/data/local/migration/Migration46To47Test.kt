package uk.jnna.chat.data.local.migration

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * §15: 46 → 47 adds `conversations.isArchived` and rewrites nothing.
 *
 * The risk of this step is an upgrade that quietly hides a conversation: every existing row must
 * come out with `isArchived = 0` so the main list looks exactly as it did before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration46To47Test {
    @Test
    fun `existing conversations stay visible and gain the archived flag`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "conversations-46-47-migration"
        context.deleteDatabase(name)
        fun open(version: Int) = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE `conversations` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                                "`lastUpdated` INTEGER NOT NULL, `isPinned` INTEGER NOT NULL DEFAULT 0, " +
                                "PRIMARY KEY(`id`))",
                        )
                        db.execSQL("INSERT INTO `conversations` VALUES ('c1','旧会话',10,0)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        MIGRATION_46_47.migrate(db)
                    }
                }).build(),
        )
        try {
            open(46).use { it.writableDatabase }
            open(47).use { helper ->
                helper.readableDatabase.query(
                    "SELECT title, isArchived FROM `conversations`",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("旧会话", it.getString(0))
                    assertEquals(0, it.getInt(1))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `room schema and database registration include migration 46 to 47`() {
        val root = locateRepositoryRoot()
        val schema = File(
            root,
            "app/schemas/uk.jnna.chat.data.local.ChatDatabase/47.json",
        ).readText()
        val database = File(
            root,
            "app/src/main/java/uk/jnna/chat/data/local/ChatDatabase.kt",
        ).readText()

        assertTrue(schema.contains("\"version\": 47"))
        assertTrue(schema.contains("\"fieldPath\": \"isArchived\""))
        assertTrue(database.contains("const val CURRENT_VERSION = 47"))
        assertTrue(
            Regex("MIGRATION_45_46,\\s*MIGRATION_46_47,").containsMatchIn(database),
        )
    }

    private fun locateRepositoryRoot(): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            if (File(directory, "app/schemas").isDirectory) return directory
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Repository root not found")
    }
}
