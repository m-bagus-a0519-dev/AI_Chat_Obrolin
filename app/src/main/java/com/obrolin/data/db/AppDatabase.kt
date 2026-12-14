package com.obrolin.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProviderEntity::class,
        ModelEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        AttachmentEntity::class,
        UsageLogEntity::class,
        FolderEntity::class,
        TagEntity::class,
        ConversationTagEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun providers(): ProviderDao
    abstract fun models(): ModelDao
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun attachments(): AttachmentDao
    abstract fun usage(): UsageDao
    abstract fun foldersTags(): FolderTagDao

    companion object {
        /*
         * Catatan bug v0.1.1: versi awal membuat indeks parsial "one_active_provider" lewat callback,
         * di luar skema Room. Saat upgrade, Room memvalidasi skema, menemukan indeks yang tidak
         * dikenal, lalu crash. Indeks itu dihapus; aturan "satu penyedia aktif" dijaga oleh transaksi
         * di ProviderRepository.activate().
         *
         * Aturan migrasi agar validasi Room lolos:
         * - kolom baru nullable: ALTER TABLE ... ADD COLUMN x TEXT (tanpa DEFAULT)
         * - kolom baru NOT NULL: harus pakai DEFAULT yang sama dengan @ColumnInfo(defaultValue)
         * - tabel baru: CREATE TABLE persis seperti yang dibuat Room (tanpa index/foreign key tambahan)
         */
        private const val DROP_OLD_INDEX = "DROP INDEX IF EXISTS one_active_provider"

        /** v1 -> v2: kolom asal cabang percakapan + buang indeks lama. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(DROP_OLD_INDEX)
                db.execSQL("ALTER TABLE conversations ADD COLUMN forkedFromConversationId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN forkedFromMessageId TEXT")
            }
        }

        /** v2 -> v3: database v2 yang dibuat baru masih punya indeks lama; buang juga. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(DROP_OLD_INDEX)
            }
        }

        /** v3 -> v4: ringkasan, judul otomatis, folder/tag, reasoning, sumber web, bandingkan model. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(DROP_OLD_INDEX)
                db.execSQL("ALTER TABLE messages ADD COLUMN toolTrace TEXT")
                db.execSQL("ALTER TABLE models ADD COLUMN toolCall INTEGER")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(DROP_OLD_INDEX)
                db.execSQL("ALTER TABLE conversations ADD COLUMN folderId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN summary TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN summaryUpToMessageId TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN autoTitled INTEGER NOT NULL DEFAULT 0")
                // Chat lama tidak perlu diberi judul ulang.
                db.execSQL("UPDATE conversations SET autoTitled = 1")
                db.execSQL("ALTER TABLE messages ADD COLUMN reasoning TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN sourcesJson TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN compareGroupId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN isSelected INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE TABLE IF NOT EXISTS `folders` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `tags` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_tags` (`conversationId` TEXT NOT NULL, `tagId` TEXT NOT NULL, PRIMARY KEY(`conversationId`, `tagId`))")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "obrolin.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration()
                .build()
    }
}
