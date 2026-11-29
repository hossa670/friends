package com.example.fakeloc;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;

public class MainActivity extends Activity {
    private MapView map;
    private Marker marker;
    private MyLocationNewOverlay myLocationOverlay;
    private GeoPoint sel = null;
    private int currentLayerIndex = 0;

    private Button btn;
    private TextView statusTitle;
    private TextView info;
    private EditText searchBox;
    private ImageView layerBtn;

    private OnlineTileSourceBase googleNormal;
    private OnlineTileSourceBase googleHybrid;
    private OnlineTileSourceBase googleTraffic;
    private OnlineTileSourceBase googleTerrain;

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);

        if (getActionBar() != null) {
            getActionBar().hide();
        }

        Configuration.getInstance().load(this, getSharedPreferences("osm", 0));
        Configuration.getInstance().setUserAgentValue("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36");

        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Color.parseColor("#FFFFFF"));
            if (Build.VERSION.SDK_INT >= 23) {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        }

        requestNeededPermissions();

        googleNormal = createGoogleTileSource("GoogleMapsAR", "m");
        googleHybrid = createGoogleTileSource("GoogleHybridAR", "y");
        googleTraffic = createGoogleTileSource("GoogleTrafficAR", "m,traffic");
        googleTerrain = createGoogleTileSource("GoogleTerrainAR", "p");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F1F3F4"));

        // 1. الخريطة بواجهة خرائط جوجل المحدثة
        map = new MapView(this);
        map.setTileSource(googleNormal);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.getController().setZoom(16.0);
        map.getController().setCenter(new GeoPoint(30.0444, 31.2357));
        root.addView(map, new FrameLayout.LayoutParams(-1, -1));

        // 2. الدائرة الزرقاء لمكانك الحقيقي
        GpsMyLocationProvider provider = new GpsMyLocationProvider(this);
        provider.addLocationSource(LocationManager.NETWORK_PROVIDER);
        myLocationOverlay = new MyLocationNewOverlay(provider, map);
        Bitmap blueDot = createBlueDotBitmap();
        myLocationOverlay.setPersonIcon(blueDot);
        myLocationOverlay.setDirectionArrow(blueDot, blueDot);
        myLocationOverlay.setPersonAnchor(0.5f, 0.5f);
        myLocationOverlay.setDirectionAnchor(0.5f, 0.5f);
        myLocationOverlay.setDrawAccuracyEnabled(true);
        map.getOverlays().add(myLocationOverlay);

        // 3. العلامة الحمراء لتحديد الموقع الوهمي
        marker = new Marker(map);
        marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        marker.setIcon(createRedTrianglePinDrawable());
        marker.setEnabled(false);

        map.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                select(p, false);
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                select(p, false);
                return true;
            }
        }));
        map.getOverlays().add(marker);

        // 4. شريط البحث العلوي
        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(dp(16), dp(6), dp(10), dp(6));
        searchBar.setBackground(makeRoundedBg(Color.WHITE, dp(28), Color.parseColor("#DADCE0"), dp(1)));
        searchBar.setElevation(dp(6));

        searchBox = new EditText(this);
        searchBox.setHint("ابحث هنا أو الصق إحداثيات...");
        searchBox.setSingleLine(true);
        searchBox.setBackground(null);
        searchBox.setTextColor(Color.parseColor("#202124"));
        searchBox.setHintTextColor(Color.parseColor("#70757A"));
        searchBox.setTextSize(15);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });

        LinearLayout.LayoutParams searchBoxLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        searchBar.addView(searchBox, searchBoxLp);

        TextView goBtn = new TextView(this);
        goBtn.setText("بحث");
        goBtn.setTextColor(Color.parseColor("#1A73E8"));
        goBtn.setTypeface(null, Typeface.BOLD);
        goBtn.setTextSize(14);
        goBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        goBtn.setOnClickListener(v -> performSearch());
        searchBar.addView(goBtn);

        FrameLayout.LayoutParams searchLp = new FrameLayout.LayoutParams(-1, -2);
        searchLp.gravity = Gravity.TOP;
        searchLp.setMargins(dp(14), dp(14), dp(14), 0);
        root.addView(searchBar, searchLp);

        // 5. أيقونة الطبقات (زي خرائط جوجل - شوارع وبيوت وقمر صناعي)
        layerBtn = new ImageView(this);
        layerBtn.setImageBitmap(createLayersIconBitmap(Color.parseColor("#3C4043")));
        layerBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        layerBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        layerBtn.setBackground(makeRoundedBg(Color.WHITE, dp(24), Color.parseColor("#E0E0E0"), dp(1)));
        layerBtn.setElevation(dp(6));
        layerBtn.setOnClickListener(v -> showLayersMenu());

        FrameLayout.LayoutParams layerLp = new FrameLayout.LayoutParams(dp(48), dp(48));
        layerLp.gravity = Gravity.TOP | Gravity.END;
        layerLp.setMargins(0, dp(76), dp(14), 0);
        root.addView(layerBtn, layerLp);

        // 6. زر "موقعي" الدائري
        TextView myLocBtn = new TextView(this);
        myLocBtn.setText("◎");
        myLocBtn.setGravity(Gravity.CENTER);
        myLocBtn.setTextColor(Color.parseColor("#1A73E8"));
        myLocBtn.setTextSize(22);
        myLocBtn.setBackground(makeRoundedBg(Color.WHITE, dp(26), Color.parseColor("#E0E0E0"), dp(1)));
        myLocBtn.setElevation(dp(6));
        myLocBtn.setOnClickListener(v -> moveToRealLocation());

        FrameLayout.LayoutParams myLocLp = new FrameLayout.LayoutParams(dp(52), dp(52));
        myLocLp.gravity = Gravity.BOTTOM | Gravity.END;
        myLocLp.setMargins(0, 0, dp(14), dp(156));
        root.addView(myLocBtn, myLocLp);

        // 7. الكارت السفلي
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(10), dp(18), dp(18));
        panel.setBackground(makeTopRoundedBg(Color.WHITE, dp(22)));
        panel.setElevation(dp(10));

        View handle = new View(this);
        handle.setBackground(makeRoundedBg(Color.parseColor("#DADCE0"), dp(3), 0, 0));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(10);
        panel.addView(handle, handleLp);

        statusTitle = new TextView(this);
        statusTitle.setTextColor(Color.parseColor("#202124"));
        statusTitle.setTextSize(15);
        statusTitle.setTypeface(null, Typeface.BOLD);
        statusTitle.setText("موقعي الحالي (الوضع العادي)");
        panel.addView(statusTitle);

        info = new TextView(this);
        info.setTextColor(Color.parseColor("#5F6368"));
        info.setTextSize(13);
        info.setPadding(0, dp(2), 0, dp(12));
        info.setText("اضغط على أي مكان على الخريطة لتحديد موقع وهمي");
        panel.addView(info);

        btn = new Button(this);
        btn.setAllCaps(false);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(15);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setOnClickListener(v -> toggle());
        panel.addView(btn, new LinearLayout.LayoutParams(-1, dp(48)));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM;
        root.addView(panel, lp);

        setContentView(root);

        syncWithServiceState();
        if (!MockService.isActive) {
            enableRealLocationTracking();
        }
    }

    private OnlineTileSourceBase createGoogleTileSource(String name, final String lyrs) {
        String[] urls = {
                "https://mt0.google.com/vt/lyrs=" + lyrs + "&hl=ar&",
                "https://mt1.google.com/vt/lyrs=" + lyrs + "&hl=ar&",
                "https://mt2.google.com/vt/lyrs=" + lyrs + "&hl=ar&",
                "https://mt3.google.com/vt/lyrs=" + lyrs + "&hl=ar&"
        };
        return new OnlineTileSourceBase(name, 1, 20, 256, ".png", urls) {
            @Override
            public String getTileURLString(long pMapTileIndex) {
                return getBaseUrl()
                        + "x=" + MapTileIndex.getX(pMapTileIndex)
                        + "&y=" + MapTileIndex.getY(pMapTileIndex)
                        + "&z=" + MapTileIndex.getZoom(pMapTileIndex);
            }
        };
    }

    private void showLayersMenu() {
        final String[] options = {
                "عادي (شوارع)",
                "قمر صناعي (بيوت وشوارع)",
                "حركة المرور",
                "تضاريس"
        };
        new AlertDialog.Builder(this)
                .setTitle("نوع الخريطة")
                .setSingleChoiceItems(options, currentLayerIndex, (dialog, which) -> {
                    currentLayerIndex = which;
                    if (which == 0) {
                        map.setTileSource(googleNormal);
                        layerBtn.setImageBitmap(createLayersIconBitmap(Color.parseColor("#3C4043")));
                    } else if (which == 1) {
                        map.setTileSource(googleHybrid);
                        layerBtn.setImageBitmap(createLayersIconBitmap(Color.parseColor("#1A73E8")));
                    } else if (which == 2) {
                        map.setTileSource(googleTraffic);
                        layerBtn.setImageBitmap(createLayersIconBitmap(Color.parseColor("#1A73E8")));
                    } else {
                        map.setTileSource(googleTerrain);
                        layerBtn.setImageBitmap(createLayersIconBitmap(Color.parseColor("#1A73E8")));
                    }
                    map.invalidate();
                    dialog.dismiss();
                })
                .setNeutralButton("عرض الشارع (Street View)", (d, w) -> openStreetView())
                .setNegativeButton("إغلاق", null)
                .show();
    }

    private void openStreetView() {
        double lat = sel != null ? sel.getLatitude() : map.getMapCenter().getLatitude();
        double lon = sel != null ? sel.getLongitude() : map.getMapCenter().getLongitude();
        Uri uri = Uri.parse(String.format(Locale.US, "google.streetview:cbll=%f,%f", lat, lon));
        Intent i = new Intent(Intent.ACTION_VIEW, uri);
        i.setPackage("com.google.android.apps.maps");
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                i.setPackage(null);
                startActivity(i);
            } catch (Exception ex) {
                Toast.makeText(this, "تعذر فتح عرض الشارع على الجهاز", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= 23) {
            String[] perms = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
            requestPermissions(perms, 1);
        }
    }

    private boolean hasLocationPermission() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void enableRealLocationTracking() {
        if (!hasLocationPermission()) return;
        myLocationOverlay.enableMyLocation();
        myLocationOverlay.enableFollowLocation();

        GeoPoint last = getLastRealLocation();
        if (last != null) {
            map.getController().setZoom(16.5);
            map.getController().setCenter(last);
        }

        myLocationOverlay.runOnFirstFix(() -> runOnUiThread(() -> {
            if (!MockService.isActive && sel == null) {
                GeoPoint myLoc = myLocationOverlay.getMyLocation();
                if (myLoc != null) {
                    map.getController().animateTo(myLoc, 16.5, 600L);
                }
            }
        }));
    }

    private GeoPoint getLastRealLocation() {
        if (!hasLocationPermission()) return null;
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            Location best = null;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) {
                        best = l;
                    }
                } catch (Exception ignored) {}
            }
            if (best != null) {
                return new GeoPoint(best.getLatitude(), best.getLongitude());
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void moveToRealLocation() {
        if (MockService.isActive) {
            GeoPoint p = new GeoPoint(MockService.currentLat, MockService.currentLon);
            map.getController().animateTo(p, 16.5, 500L);
            return;
        }
        if (!hasLocationPermission()) {
            requestNeededPermissions();
            return;
        }
        myLocationOverlay.enableMyLocation();
        myLocationOverlay.enableFollowLocation();
        GeoPoint loc = myLocationOverlay.getMyLocation();
        if (loc == null) loc = getLastRealLocation();
        if (loc != null) {
            map.getController().animateTo(loc, 16.5, 500L);
        } else {
            Toast.makeText(this, "جاري تحديد موقعك الحقيقي...", Toast.LENGTH_SHORT).show();
        }
    }

    private void performSearch() {
        String q = searchBox.getText().toString().trim();
        if (q.isEmpty()) return;

        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);

        try {
            String[] a = q.split("[,،\\s]+");
            if (a.length >= 2) {
                double lat = Double.parseDouble(a[0]);
                double lon = Double.parseDouble(a[1]);
                select(new GeoPoint(lat, lon), true);
                return;
            }
        } catch (Exception ignored) {}

        Toast.makeText(this, "جاري البحث...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                String urlStr = "https://nominatim.openstreetmap.org/search?format=json&limit=1&accept-language=ar&q="
                        + URLEncoder.encode(q, "UTF-8");
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setRequestProperty("User-Agent", "HossaMapsApp/2.0");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);

                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONArray arr = new JSONArray(sb.toString());
                if (arr.length() > 0) {
                    JSONObject obj = arr.getJSONObject(0);
                    double lat = Double.parseDouble(obj.getString("lat"));
                    double lon = Double.parseDouble(obj.getString("lon"));
                    runOnUiThread(() -> select(new GeoPoint(lat, lon), true));
                } else {
                    runOnUiThread(() -> Toast.makeText(this, "لم يتم العثور على المكان", Toast.LENGTH_SHORT).show());
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "تأكد من الاتصال بالإنترنت", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void select(GeoPoint p, boolean center) {
        sel = p;
        myLocationOverlay.disableFollowLocation();
        marker.setPosition(p);
        marker.setEnabled(true);
        if (center) {
            map.getController().animateTo(p, 16.5, 500L);
        }
        map.invalidate();

        if (MockService.isActive) {
            sendStart();
        }
        updateBottomUI();
    }

    private boolean mockAllowed() {
        try {
            AppOpsManager ops = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
            return ops.checkOp(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), getPackageName())
                    == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private void sendStart() {
        Intent i = new Intent(this, MockService.class);
        i.putExtra("lat", sel.getLatitude());
        i.putExtra("lon", sel.getLongitude());
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void toggle() {
        if (!MockService.isActive) {
            if (!mockAllowed()) {
                Toast.makeText(this, "فعّل خيارات المطور واختار التطبيق ده في تطبيق الموقع الوهمي", Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                } catch (Exception ignored) {}
                return;
            }
            if (sel == null) {
                sel = new GeoPoint(map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude());
                marker.setPosition(sel);
                marker.setEnabled(true);
            }
            myLocationOverlay.disableFollowLocation();
            myLocationOverlay.disableMyLocation();
            map.invalidate();
            sendStart();
        } else {
            stopService(new Intent(this, MockService.class));
            sel = null;
            marker.setEnabled(false);
            map.invalidate();
            enableRealLocationTracking();
            updateBottomUI();
        }
    }

    private void syncWithServiceState() {
        if (MockService.isActive) {
            sel = new GeoPoint(MockService.currentLat, MockService.currentLon);
            myLocationOverlay.disableFollowLocation();
            myLocationOverlay.disableMyLocation();
            marker.setPosition(sel);
            marker.setEnabled(true);
            map.getController().setCenter(sel);
        } else {
            if (hasLocationPermission()) {
                myLocationOverlay.enableMyLocation();
            }
        }
        map.invalidate();
        updateBottomUI();
    }

    private void updateBottomUI() {
        if (MockService.isActive && sel != null) {
            statusTitle.setText("الموقع الوهمي نشط الآن");
            statusTitle.setTextColor(Color.parseColor("#188038"));
            info.setText(String.format(Locale.US, "%.6f, %.6f", sel.getLatitude(), sel.getLongitude()));
            btn.setText("إيقاف الموقع الوهمي");
            btn.setBackground(makeRoundedBg(Color.parseColor("#D93025"), dp(24), 0, 0));
        } else if (sel != null) {
            statusTitle.setText("الموقع المحدد");
            statusTitle.setTextColor(Color.parseColor("#202124"));
            info.setText(String.format(Locale.US, "%.6f, %.6f", sel.getLatitude(), sel.getLongitude()));
            btn.setText("ابدأ الموقع الوهمي");
            btn.setBackground(makeRoundedBg(Color.parseColor("#1A73E8"), dp(24), 0, 0));
        } else {
            statusTitle.setText("موقعي الحالي (الوضع العادي)");
            statusTitle.setTextColor(Color.parseColor("#202124"));
            info.setText("اضغط على أي مكان على الخريطة لتحديد موقع وهمي");
            btn.setText("ابدأ الموقع الوهمي");
            btn.setBackground(makeRoundedBg(Color.parseColor("#1A73E8"), dp(24), 0, 0));
        }
    }

    // أيقونة الطبقات (المربعات اللي فوق بعض زي جوجل مابس)
    private Bitmap createLayersIconBitmap(int color) {
        int size = dp(28);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(2f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);

        float cx = size / 2f;
        float padX = dp(3f);

        Path top = new Path();
        top.moveTo(cx, dp(3f));
        top.lineTo(size - padX, dp(9.5f));
        top.lineTo(cx, dp(16f));
        top.lineTo(padX, dp(9.5f));
        top.close();
        c.drawPath(top, p);

        Path mid = new Path();
        mid.moveTo(padX, dp(14.5f));
        mid.lineTo(cx, dp(20.5f));
        mid.lineTo(size - padX, dp(14.5f));
        c.drawPath(mid, p);

        Path bot = new Path();
        bot.moveTo(padX, dp(19f));
        bot.lineTo(cx, dp(25f));
        bot.lineTo(size - padX, dp(19f));
        c.drawPath(bot, p);

        return bmp;
    }

    // دائرة زرقاء لمكانك الحقيقي زي خرائط جوجل
    private Bitmap createBlueDotBitmap() {
        int size = dp(32);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float center = size / 2f;

        p.setColor(Color.parseColor("#381A73E8"));
        c.drawCircle(center, center, dp(15), p);

        p.setColor(Color.WHITE);
        c.drawCircle(center, center, dp(9), p);

        p.setColor(Color.parseColor("#1A73E8"));
        c.drawCircle(center, center, dp(6.5f), p);

        return bmp;
    }

    // مثلث/مؤشر أحمر واضح لتحديد الموقع الوهمي
    private BitmapDrawable createRedTrianglePinDrawable() {
        int w = dp(32);
        int h = dp(36);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        Path tri = new Path();
        tri.moveTo(w / 2f, h - dp(2));
        tri.lineTo(dp(3), dp(5));
        tri.lineTo(w - dp(3), dp(5));
        tri.close();

        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(dp(3));
        border.setColor(Color.WHITE);
        border.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(tri, border);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.parseColor("#EA4335"));
        c.drawPath(tri, fill);

        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(Color.WHITE);
        c.drawCircle(w / 2f, dp(13), dp(3.5f), dot);

        return new BitmapDrawable(getResources(), bmp);
    }

    private GradientDrawable makeRoundedBg(int fillColor, int radius, int strokeColor, int strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(strokeWidth, strokeColor);
        return d;
    }

    private GradientDrawable makeTopRoundedBg(int fillColor, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!MockService.isActive) {
            enableRealLocationTracking();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        MockService.stateListener = this::syncWithServiceState;
        syncWithServiceState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        MockService.stateListener = null;
        map.onPause();
        if (myLocationOverlay != null) {
            myLocationOverlay.disableMyLocation();
        }
    }
}
