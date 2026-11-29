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
import android.os.SystemClock;
import android.widget.Toast;

public class MockService extends Service {
    public static volatile boolean isActive = false;
    public static volatile double currentLat = 30.0444;
    public static volatile double currentLon = 31.2357;

    private static final String CHANNEL_ID = "fakeloc_v2";
    private static final String PREFS = "mock_state";
    private static final String[] MAIN_PROVIDERS = {
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
    };

    private LocationManager lm;
    private HandlerThread workerThread;
    private Handler workerHandler;
    private boolean fusedAdded = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isActive) return;
            push();
            if (workerHandler != null) {
                workerHandler.postDelayed(this, 500);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        workerThread = new HandlerThread("MockLocWorker");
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
                    .apply();
        } else {
            try {
                currentLat = Double.parseDouble(sp.getString("lat", String.valueOf(currentLat)));
                currentLon = Double.parseDouble(sp.getString("lon", String.valueOf(currentLon)));
            } catch (Exception ignored) {}
        }

        startFg();

        if (!isActive) {
            if (!setup()) {
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            }
            isActive = true;
            workerHandler.removeCallbacks(tick);
            workerHandler.post(tick);
        } else {
            workerHandler.post(this::push);
        }

        return START_REDELIVER_INTENT;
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

        String coords = String.format(java.util.Locale.US, "%.5f, %.5f", currentLat, currentLon);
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
        try {
            for (String p : MAIN_PROVIDERS) {
                addProvider(p);
            }
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    addProvider(LocationManager.FUSED_PROVIDER);
                    fusedAdded = true;
                } catch (Exception ignored) {
                    fusedAdded = false;
                }
            }
            return true;
        } catch (Exception e) {
            new Handler(getMainLooper()).post(() ->
                    Toast.makeText(this, "اختار التطبيق ده كـ تطبيق الموقع الوهمي من خيارات المطور", Toast.LENGTH_LONG).show());
            return false;
        }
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
        for (String p : MAIN_PROVIDERS) {
            pushToProvider(p);
        }
        if (fusedAdded && Build.VERSION.SDK_INT >= 31) {
            pushToProvider(LocationManager.FUSED_PROVIDER);
        }
    }

    private void pushToProvider(String provider) {
        try {
            Location l = new Location(provider);
            l.setLatitude(currentLat);
            l.setLongitude(currentLon);
            l.setAccuracy(3.0f);
            l.setAltitude(15.0);
            l.setSpeed(0.0f);
            l.setBearing(0.0f);
            l.setTime(System.currentTimeMillis());
            l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            if (Build.VERSION.SDK_INT >= 26) {
                l.setVerticalAccuracyMeters(2.0f);
                l.setSpeedAccuracyMetersPerSecond(0.1f);
                l.setBearingAccuracyDegrees(0.1f);
            }
            lm.setTestProviderLocation(provider, l);
        } catch (IllegalArgumentException e) {
            try {
                addProvider(provider);
            } catch (Exception ignored) {}
        } catch (Exception ignored) {}
    }

    private void cleanup() {
        isActive = false;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(tick);
        }
        if (lm != null) {
            for (String p : MAIN_PROVIDERS) {
                removeSafe(p);
            }
            if (fusedAdded && Build.VERSION.SDK_INT >= 31) {
                removeSafe(LocationManager.FUSED_PROVIDER);
            }
        }
        fusedAdded = false;
    }

    private void removeSafe(String provider) {
        try {
            lm.setTestProviderEnabled(provider, false);
            lm.removeTestProvider(provider);
        } catch (Exception ignored) {}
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
