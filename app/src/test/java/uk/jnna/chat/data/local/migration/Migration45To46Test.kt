package uk.jnna.chat.data.local.migration

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Group overhaul §10.1: 45 → 46 adds five columns and rewrites nothing.
 *
 * The dangerous part of a group migration is not the `ALTER` itself but what an upgraded row may
 * gain: `imageGeneration` must stay off and `sortOrder` must stay 0, otherwise an upgrade would
 * silently reorder a group or hand every member the ability to spend the owner's key.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration45To46Test {
    @Test
    fun `existing groups and members keep their data and gain safe defaults`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "group-45-46-migration"
        context.deleteDatabase(name)
        fun open(version: Int) = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE `groups` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                                "`listenMode` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                                "PRIMARY KEY(`id`))",
                        )
                        db.execSQL(
                            "CREATE TABLE `group_members` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, " +
                                "`name` TEXT NOT NULL, `rolePrompt` TEXT NOT NULL, " +
                                "`userPrompt` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                                "`temperature` REAL NOT NULL, `maxOutput` INTEGER NOT NULL, " +
                                "`thinkingLevel` TEXT NOT NULL, `webSearch` INTEGER NOT NULL, " +
                                "`avatarUri` TEXT, `roleLabel` TEXT NOT NULL, `color` INTEGER NOT NULL, " +
                                "`triggers` TEXT NOT NULL, PRIMARY KEY(`id`))",
                        )
                        db.execSQL("INSERT INTO `groups` VALUES ('g1','产品群','all',10)")
                        db.execSQL(
                            "INSERT INTO `group_members` VALUES " +
                                "('m1','g1','甲','你是甲','','qwen-plus',0.7,2048,'medium',1,NULL,'产品',100,'')",
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        MIGRATION_45_46.migrate(db)
                    }
                }).build(),
        )
        try {
            open(45).use { it.writableDatabase }
            open(46).use { helper ->
                helper.readableDatabase.query(
                    "SELECT name, listenMode, avatarUri, imageGenModel, maxImagesPerTurn FROM `groups`",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("产品群", it.getString(0))
                    assertEquals("all", it.getString(1))
                    assertNull(it.getString(2))
                    assertNull(it.getString(3))
                    assertEquals(1, it.getInt(4))
                }
                helper.readableDatabase.query(
                    "SELECT name, model, triggers, sortOrder, imageGeneration FROM `group_members`",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("甲", it.getString(0))
                    assertEquals("qwen-plus", it.getString(1))
                    assertEquals("", it.getString(2))
                    assertEquals(0, it.getInt(3))
                    assertEquals(0, it.getInt(4))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `room schema and database registration include migration 45 to 46`() {
        val root = locateRepositoryRoot()
        val schema = File(
            root,
            "app/schemas/uk.jnna.chat.data.local.ChatDatabase/46.json",
        ).readText()
        val database = File(
            root,
            "app/src/main/java/uk/jnna/chat/data/local/ChatDatabase.kt",
        ).readText()
        val groupEntity = File(
            root,
            "app/src/main/java/uk/jnna/chat/data/local/GroupEntity.kt",
        ).readText()

        assertTrue(schema.contains("\"version\": 46"))
        assertTrue(schema.contains("\"fieldPath\": \"sortOrder\""))
        assertTrue(schema.contains("\"fieldPath\": \"imageGeneration\""))
        assertTrue(schema.contains("\"fieldPath\": \"imageGenModel\""))
        assertTrue(schema.contains("\"fieldPath\": \"maxImagesPerTurn\""))
        // §15 moved the pin to 47 (`conversations.isArchived`); 45 → 46 itself is unchanged.
        assertTrue(database.contains("const val CURRENT_VERSION = 47"))
        assertTrue(
            Regex("MIGRATION_44_45,\\s*MIGRATION_45_46,\\s*MIGRATION_46_47,")
                .containsMatchIn(database),
        )
        // §10.1: all three ordering queries moved, not just the suspend one.
        assertEquals(3, Regex("ORDER BY sortOrder ASC, rowid ASC").findAll(groupEntity).count())
    }

    private fun locateRepositoryRoot(): File {
        var directory = File(requireNotNull(System.getProperty("user.dir"))).absoluteFile
        repeat(8) {
            if (File(directory, "app/schemas").isDirectory) return directory
            directory = directory.parentFile ?: error("Reached filesystem root")
        }
        error("Unable to locate repository root")
    }
}
