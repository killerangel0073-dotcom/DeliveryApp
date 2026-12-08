package com.gruposanangel.delivery.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ClienteEntity::class,
        ProductoEntity::class,
        VentaEntity::class,
        VentaDetalleEntity::class,
        UsuarioEntity::class,
        LocationEntity::class,
        RutaEntity::class,
        MovimientoInventarioEntity::class,
        GastoEntity::class,
        OrdenTransferenciaEntity::class,
        OrdenTransferenciaDetalleEntity::class,
        VisitaEntity::class,
        ItinerarioEntity::class
    ],
    version = 43,
    exportSchema = true
)
@androidx.room.TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun clienteDao(): ClienteDao
    abstract fun productoDao(): ProductoDao
    abstract fun VentaDao(): VentaDao
    abstract fun usuarioDao(): UsuarioDao
    abstract fun locationDao(): LocationDao
    abstract fun rutaDao(): RutaDao
    abstract fun movimientoInventarioDao(): MovimientoInventarioDao
    abstract fun gastoDao(): GastoDao
    abstract fun ordenTransferenciaDao(): OrdenTransferenciaDao
    abstract fun visitaDao(): VisitaDao
    abstract fun itinerarioDao(): ItinerarioDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ventas ADD COLUMN distanciaAlClienteMetros REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE ventas ADD COLUMN precisionGpsMetros REAL NOT NULL DEFAULT -1.0")
                db.execSQL("ALTER TABLE ventas ADD COLUMN tiempoPermanenciaSeg INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ventas ADD COLUMN horaLlegadaLocal INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ventas ADD COLUMN origenValidacion TEXT NOT NULL DEFAULT 'NO_VERIFICADO'")
                db.execSQL("ALTER TABLE ventas ADD COLUMN alertaMockGps INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ventas ADD COLUMN visitaId TEXT")

                db.execSQL("ALTER TABLE ubicaciones_pendientes ADD COLUMN isMock INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `visitas_auditoria` (
                        `id` TEXT NOT NULL,
                        `clienteId` TEXT NOT NULL,
                        `clienteNombre` TEXT NOT NULL,
                        `vendedorId` TEXT NOT NULL,
                        `rutaId` TEXT NOT NULL,
                        `fechaDia` TEXT NOT NULL,
                        `horaLlegada` INTEGER NOT NULL,
                        `horaSalida` INTEGER NOT NULL,
                        `tiempoPermanenciaSeg` INTEGER NOT NULL,
                        `distanciaMinimaMetros` REAL NOT NULL,
                        `mejorPrecisionMetros` REAL NOT NULL,
                        `latLlegada` REAL NOT NULL,
                        `lngLlegada` REAL NOT NULL,
                        `latSalida` REAL NOT NULL,
                        `lngSalida` REAL NOT NULL,
                        `estado` TEXT NOT NULL,
                        `tipoValidacion` TEXT NOT NULL,
                        `ventaIdAsociada` TEXT,
                        `alertaMockGps` INTEGER NOT NULL,
                        `sincronizado` INTEGER NOT NULL,
                        `intentosSync` INTEGER NOT NULL,
                        `ultimoError` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `itinerarios_cache` (
                        `id` TEXT NOT NULL,
                        `rutaId` TEXT NOT NULL,
                        `diaSemana` TEXT NOT NULL,
                        `frecuencia` TEXT NOT NULL,
                        `activo` INTEGER NOT NULL,
                        `clientesOrdenadosJson` TEXT NOT NULL,
                        `lastUpdated` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "mi_base_de_datos"
                )
                    .addMigrations(MIGRATION_42_43)
                    .fallbackToDestructiveMigrationFrom(true, *(1..41).toList().toIntArray())
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
