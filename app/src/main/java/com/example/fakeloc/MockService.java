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

    private static final String CHANNEL_ID = "fakeloc_v3";
    private static final String PREFS = "mock_state";

    private LocationManager lm;
    private Handler mainHandler;
    private HandlerThread workerThread;
    private Handler workerHandler;
    private final List<String> activeProviders = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isActive) return;
            push();
            if (workerHandler != null) {
                workerHandler.postDelayed(this, 400);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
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
                cleanup();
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

        notifyUI();
        return START_REDELIVER_INTENT;
    }

    private void notifyUI() {
        Runnable r = stateListener;
        if (r != null && mainHandler != null) {
            mainHandler.post(r);
        }
    }

    private void startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >=
