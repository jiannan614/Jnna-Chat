package uk.jnna.chat.data.local.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds first-token latency (TTFT) to messages so the optional token-stats footer can show it.
 *
 * Nullable and defaulted to NULL: messages generated before this migration simply show no
 * first-token figure instead of a fabricated zero.
 */
val MIGRATION_37_38 = object : Migration(37, 38) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN firstTokenLatencyMs INTEGER")
    }
}
