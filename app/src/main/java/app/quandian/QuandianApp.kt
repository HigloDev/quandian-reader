package app.quandian

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.quandian.data.db.MIGRATION_1_2
import app.quandian.data.db.MIGRATION_2_3
import app.quandian.data.db.MIGRATION_3_4
import app.quandian.data.db.MIGRATION_4_5
import app.quandian.data.db.MIGRATION_5_6
import app.quandian.data.db.MIGRATION_6_7
import app.quandian.data.db.MIGRATION_7_8
import app.quandian.data.db.QuandianDb
import app.quandian.data.exports.ExportService
import app.quandian.data.imports.ImportService
import app.quandian.data.prefs.SettingsStore
import app.quandian.data.repo.DocumentRepository
import app.quandian.data.repo.MarkRepository
import app.quandian.data.repo.SearchService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 手动依赖注入。
 *
 * 不用 Hilt：这个应用只有 7 个对象，一个手写容器比注解处理器更快、更好读，
 * 也让 core 与 data 层能在纯 JVM 上被测。
 */
class QuandianApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val db: QuandianDb by lazy {
        Room.databaseBuilder(this, QuandianDb::class.java, QuandianDb.NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
            .build()
    }

    val settings: SettingsStore by lazy { SettingsStore(this) }

    val documents: DocumentRepository by lazy {
        DocumentRepository(db, ImportService(this))
    }

    val marks: MarkRepository by lazy { MarkRepository(db.marks()) }

    val search: SearchService by lazy { SearchService(db.docs(), db.marks(), db.search()) }

    val exporter: ExportService by lazy { ExportService(this, documents, marks) }

    override fun onCreate() {
        super.onCreate()
        qd.xml.Xml.factory = { app.quandian.ui.formats.AndroidXml.newSeq(it) }
        // Capture before any activity opens Room. An existing, empty database is an empty shelf.
        if (!getDatabasePath(QuandianDb.NAME).exists()) {
            appScope.launch {
                runCatching { ImportService(this@QuandianApp).seedSamples() }
            }
        }
    }
}

val Context.quandian: QuandianApp
    get() = applicationContext as QuandianApp
