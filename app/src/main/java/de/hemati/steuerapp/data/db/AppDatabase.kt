package de.hemati.steuerapp.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Room database backed by SQLCipher: all metadata (receipts, tax profile,
 * return drafts) is encrypted at rest with a passphrase supplied at open time.
 *
 * The passphrase itself is generated randomly and wrapped with Tink + Android
 * Keystore (see [de.hemati.steuerapp.security.DbPassphraseProvider]); it is
 * never hardcoded and never persisted in plaintext.
 */
@Database(
    entities = [
        ReceiptEntity::class,
        TaxProfileEntity::class,
        TaxReturnDraftEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun receiptDao(): ReceiptDao
    abstract fun taxProfileDao(): TaxProfileDao
    abstract fun taxReturnDraftDao(): TaxReturnDraftDao

    companion object {
        private const val DB_NAME = "steuer.db"

        /**
         * v1 → v2: adds the commute columns to `tax_profile` for the
         * Entfernungspauschale. Both are nullable, so existing rows simply get
         * NULL and no commute allowance is computed until the user fills them in.
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN commuteOneWayKm INTEGER")
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN commuteDaysPerYear INTEGER")
            }
        }

        /**
         * v2 → v3: records WHICH engine produced each verdict (`receipts.verdictSource`).
         *
         * The backfill default is 'AI', not 'LOCAL': every row that exists before v3 was
         * produced by `ReceiptAnalyzer`, and stamping them LOCAL would make the new
         * provenance label lie about real history — the exact failure the column exists
         * to prevent. New rows get LOCAL from the Kotlin constructor default instead.
         *
         * The single quotes around AI are load-bearing. Room compares the entity's
         * `@ColumnInfo(defaultValue = "'AI'")` against `PRAGMA table_info`, which returns
         * a text default WITH its quotes; dropping them here would both emit invalid SQL
         * and desync the two sides, and the app would die on first open with
         * "Migration didn't properly handle receipts".
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE receipts ADD COLUMN verdictSource TEXT NOT NULL DEFAULT 'AI'",
                )
            }
        }

        /**
         * v3 → v4: the columns that let the app express a deduction in euros
         * instead of in raw sums, plus the §35a labour split.
         *
         * `tax_profile` gains the tariff inputs (income, Bundesland, church-tax
         * flag, children, home-office days, union dues) and `receipts` gains
         * `labourCostCents`.
         *
         * Only two of the seven columns are NOT NULL, and both take `DEFAULT 0`,
         * which happens to be the conservative value in each case: no church tax
         * and no children give the *smallest* estimated benefit, so a migrated
         * row can never inherit an inflated one. The rest are nullable, so
         * existing rows keep the "not recorded" state they genuinely are in
         * rather than being backfilled with a fiction.
         *
         * As with MIGRATION_2_3, the SQL defaults must match the entity's
         * `@ColumnInfo(defaultValue = …)` character for character — Room compares
         * them against `PRAGMA table_info` on first open and aborts the app if
         * they differ. Integer defaults carry no quotes; adding any would break
         * it the same way removing them broke the text default in v3.
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN annualTaxableIncomeCents INTEGER")
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN bundesland TEXT")
                db.execSQL(
                    "ALTER TABLE tax_profile ADD COLUMN churchTaxLiable " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE tax_profile ADD COLUMN numberOfChildren " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN homeOfficeDaysPerYear INTEGER")
                db.execSQL("ALTER TABLE tax_profile ADD COLUMN unionDuesCents INTEGER")
                db.execSQL("ALTER TABLE receipts ADD COLUMN labourCostCents INTEGER")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Builds (or returns the cached) encrypted database instance.
         *
         * @param passphrase raw SQLCipher passphrase bytes (from
         *   DbPassphraseProvider). The SupportOpenHelperFactory takes ownership
         *   and zeroes the array after opening the connection.
         */
        fun build(context: Context, passphrase: ByteArray): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: create(context, passphrase).also { INSTANCE = it }
            }

        private fun create(context: Context, passphrase: ByteArray): AppDatabase {
            // Load the SQLCipher native library shipped in net.zetetic:sqlcipher-android.
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DB_NAME,
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
        }
    }
}
