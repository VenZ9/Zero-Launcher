package net.kdt.pojavlaunch.zero.core;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;

/**
 * Android SQLiteOpenHelper backing {@code zero_systems.db}. Delegates all table DDL
 * and version upgrades to {@link ZeroDatabaseSchema} inside explicit transactions.
 */
public final class ZeroDatabaseHelper extends SQLiteOpenHelper {

    private static volatile ZeroDatabaseHelper sInstance;

    public static ZeroDatabaseHelper getInstance(@NonNull Context context) {
        if (sInstance == null) {
            synchronized (ZeroDatabaseHelper.class) {
                if (sInstance == null) {
                    Context appCtx = context.getApplicationContext() != null
                            ? context.getApplicationContext()
                            : context;
                    sInstance = new ZeroDatabaseHelper(appCtx);
                }
            }
        }
        return sInstance;
    }

    private ZeroDatabaseHelper(@NonNull Context context) {
        super(context, ZeroDatabaseSchema.DATABASE_NAME, null, ZeroDatabaseSchema.CURRENT_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.enableWriteAheadLogging();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            ZeroDatabaseSchema.applyInitialSchema(db::execSQL);
            db.setTransactionSuccessful();
            ZeroOperationLog.global().info("zero.db", "create",
                    "Initialized " + ZeroDatabaseSchema.DATABASE_NAME + " v" + ZeroDatabaseSchema.CURRENT_VERSION);
        } finally {
            db.endTransaction();
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.beginTransaction();
        try {
            ZeroResult<Void> res = ZeroDatabaseSchema.applyMigrations(
                    oldVersion,
                    newVersion,
                    ZeroDatabaseSchema.registeredMigrations(),
                    db::execSQL
            );
            if (res.isFailure()) {
                ZeroOperationLog.global().error(res.getError(), "upgrade");
                throw new IllegalStateException(res.getError().toString());
            }
            db.setTransactionSuccessful();
            ZeroOperationLog.global().info("zero.db", "upgrade",
                    "Upgraded " + ZeroDatabaseSchema.DATABASE_NAME + " v" + oldVersion + " -> v" + newVersion);
        } finally {
            db.endTransaction();
        }
    }
}
