package com.example.fakeloc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MockService extends Service {
    public static volatile boolean isActive = false;
    public static volatile double currentLat = 30.0444;
    public static volatile double currentLon = 31.2357;
    public static volatile Runnable stateListener = null;

    private static final String CHANNEL_ID = "fakeloc_v4";
    private static final String PREFS = "mock_state";
    private static final long PUSH_INTERVAL_MS = 250L;

    private LocationManager lm;
    private Handler mainHandler;
    private HandlerThread workerThread;
    private Handler workerHandler;
    private PowerManager.WakeLock wakeLock;
    private final List<String> activeProviders = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isActive) return;
            push();
            if (workerHandler != null) {
                workerHandler.postDelayed(this, PUSH_INTERVAL_MS);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        workerThread = new HandlerThread("MockLocWorker", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "STOP".equals(i.getAction())) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("running", false).apply();
            cleanup();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (i != null && i.hasExtra("lat") && i.hasExtra("lon")) {
            currentLat = i.getDoubleExtra("lat", currentLat);
            currentLon = i.getDoubleExtra("lon", currentLon);
            sp.edit()
                    .putString("lat", String.valueOf(currentLat))
                    .putString("lon", String.valueOf(currentLon))
                    .putBoolean("running", true)
                    .apply();
        } else {
            if (!sp.getBoolean("running", false)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            try {
                currentLat = Double.parseDouble(sp.getString("lat", String.valueOf(currentLat)));
                currentLon = Double.parseDouble(sp.getString("lon", String.valueOf(currentLon)));
            } catch (Exception ignored) {}
        }

        startFg();
        acquireWakeLock();

        if (!isActive) {
            if (!setup()) {
                sp.edit().putBoolean("running", false).apply();
                cleanup();
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
            isActive = true;
            workerHandler.removeCallbacks(tick);
            workerHandler.post(tick);
        } else {
            // تحديث النقطة فوراً بدون حذف أو إعادة إنشاء الـ Provider
            workerHandler.post(this::push);
        }

        notifyUI();
        return START_STICKY;
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fakeloc:MockWakeLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
            // يعمل بأمان حتى لو لم تُضاف صلاحية WAKE_LOCK بعد
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {}
    }

    private void notifyUI() {
        Runnable r = stateListener;
        if (r != null && mainHandler != null) {
            mainHandler.post(r);
        }
    }

    private void startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "خدمة الخرائط", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, MockService.class);
        stopIntent.setAction("STOP");
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        String coords = String.format(Locale.US, "%.5f, %.5f", currentLat, currentLon);
        Notification n = b.setContentTitle("الموقع الوهمي شغال بثبات")
                .setContentText(coords)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(openPi)
                .addAction(0, "إيقاف", stopPi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(1, n);
        }
    }

    private boolean setup() {
        activeProviders.clear();
        List<String> candidates = new ArrayList<>();
        candidates.add(LocationManager.GPS_PROVIDER);
        candidates.add(LocationManager.NETWORK_PROVIDER);
        if (Build.VERSION.SDK_INT >= 31) {
            candidates.add(LocationManager.FUSED_PROVIDER);
        }

        for (String p : candidates) {
            try {
                addProvider(p);
                activeProviders.add(p);
            } catch (SecurityException se) {
                mainHandler.post(() -> Toast.makeText(
                        this,
                        "اختار تطبيق الخرائط في (تطبيق الموقع الوهمي) من خيارات المطور",
                        Toast.LENGTH_LONG
                ).show());
                return false;
            } catch (Exception ignored) {}
        }

        if (activeProviders.isEmpty()) {
            mainHandler.post(() -> Toast.makeText(
                    this,
                    "تعذر تشغيل الموقع الوهمي، راجع خيارات المطور",
                    Toast.LENGTH_LONG
            ).show());
            return false;
        }
        return true;
    }

    private void addProvider(String provider) {
        try {
            lm.removeTestProvider(provider);
        } catch (Exception ignored) {}

        if (Build.VERSION.SDK_INT >= 31) {
            lm.addTestProvider(provider, false, false, false, false,
                    true, true, true,
                    ProviderProperties.POWER_USAGE_LOW,
                    ProviderProperties.ACCURACY_FINE);
        } else {
            lm.addTestProvider(provider, false, false, false, false,
                    true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE);
        }
        lm.setTestProviderEnabled(provider, true);
    }

    private void push() {
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtimeNanos();

        for (String p : activeProviders) {
            try {
                Location l = new Location(p);
                l.setLatitude(currentLat);
                l.setLongitude(currentLon);
                l.setAccuracy(1.0f);
                l.setAltitude(15.0);
                l.setSpeed(0.0f);
                l.setBearing(0.0f);
                l.setTime(now);
                l.setElapsedRealtimeNanos(elapsed);
                if (Build.VERSION.SDK_INT >= 26) {
                    l.setVerticalAccuracyMeters(1.0f);
                    l.setSpeedAccuracyMetersPerSecond(0.1f);
                    l.setBearingAccuracyDegrees(0.1f);
                }
                lm.setTestProviderLocation(p, l);
            } catch (IllegalArgumentException e) {
                try {
                    addProvider(p);
                } catch (Exception ignored) {}
            } catch (Exception ignored) {}
        }
    }

    private void cleanup() {
        isActive = false;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(tick);
        }
        if (lm != null) {
            for (String p : activeProviders) {
                try {
                    lm.setTestProviderEnabled(p, false);
                    lm.removeTestProvider(p);
                } catch (Exception ignored) {}
            }
        }
        activeProviders.clear();
        releaseWakeLock();
        notifyUI();
    }

    @Override
    public void onDestroy() {
        cleanup();
        if (workerThread != null) {
            workerThread.quitSafely();
        }
        super.onDestroy();
    }
}
