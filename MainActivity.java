package org.familyorganizer.client;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.TimePickerDialog;
import android.os.Build;
import android.os.SystemClock;
import android.os.CancellationSignal;
import android.hardware.biometrics.BiometricPrompt;
import android.view.WindowManager;
import android.content.Context;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.graphics.Color;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.webkit.WebResourceResponse;
import java.util.Map;
import java.util.HashMap;
import java.io.IOException;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.net.URI;
import java.util.Locale;

/** Test shell for the Organizer HTTPS web interface. No native JS bridge. */
public class MainActivity extends Activity {
    private static final int PICK_FILE = 101;
    private WebView web;
    private volatile String origin;
    private ValueCallback<Uri[]> pending;
    private Uri pendingCamera;
    
    private boolean offlineSelected;
    private static final int UNLOCK=102, NOTIFY_PERMISSION=103;
    private boolean authenticating=false, unlocked=false, initialLoaded=false;
    private long backgroundAt=0;
    private boolean protectedEntry(){return getPreferences(MODE_PRIVATE).getBoolean("deviceLock",false);}
    private void startContent(){if(initialLoaded)return;initialLoaded=true;if(origin==null)chooseServer();else open(offlineSelected || !hasNetwork());}
    private void unlocked(){authenticating=false;unlocked=true;web.setVisibility(View.VISIBLE);startContent();if(pushCategory!=null)open(false);else if(onlinePage())pushRequest("register",false);updatePushVisibility();}
    private void unlockFailed(){authenticating=false;unlocked=false;finish();}
    private void authenticate(){
        if(authenticating)return;authenticating=true;web.setVisibility(View.INVISIBLE);
        KeyguardManager km=(KeyguardManager)getSystemService(KEYGUARD_SERVICE);
        if(km==null||!km.isDeviceSecure()){toast("Настройте блокировку экрана Android для входа.");unlockFailed();return;}
        if(Build.VERSION.SDK_INT>=30){
            try{new BiometricPrompt.Builder(this).setTitle("Разблокировать Organizer")
                .setSubtitle("Подтвердите личность")
                .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(new CancellationSignal(),getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){unlocked();}
                    @Override public void onAuthenticationError(int code,CharSequence message){unlockFailed();}
                });return;}catch(Exception ignored){}
        }
        Intent i=km.createConfirmDeviceCredentialIntent("Organizer","Подтвердите PIN, пароль или графический ключ устройства");
        if(i==null){unlockFailed();return;}startActivityForResult(i,UNLOCK);
    }
    private void securityMenu(){
        boolean enabled=protectedEntry();
        new AlertDialog.Builder(this).setTitle("Защита входа")
            .setMessage(enabled?"Включена системная блокировка. Отключение требует подтверждения на следующем экране.":"Дополнительная защита при запуске и после минуты в фоне. На Android 11+ доступна системная биометрия или PIN. Пароль аккаунта остаётся отдельным.")
            .setNegativeButton("Отмена",null).setPositiveButton(enabled?"Отключить":"Включить",(d,b)->{
                KeyguardManager km=(KeyguardManager)getSystemService(KEYGUARD_SERVICE);
                if(km==null||!km.isDeviceSecure()){toast("Сначала настройте блокировку экрана Android");return;}
                if(enabled){Intent i=km.createConfirmDeviceCredentialIntent("Organizer","Подтвердите отключение защиты");if(i!=null)startActivityForResult(i,104);}
                else{getPreferences(MODE_PRIVATE).edit().putBoolean("deviceLock",true).apply();getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);authenticate();}
            }).show();
    }
    private int pushGeneration=0;
    private boolean pushBusy=false;
    private String pushCategory=null;
    private boolean onlinePage(){return web!=null&&web.getUrl()!=null&&isSameOrigin(Uri.parse(web.getUrl()))&&"/web".equals(Uri.parse(web.getUrl()).getPath());}
    private void updatePushVisibility(){OrganizerPush.visibleOnline=unlocked&&!authenticating&&onlinePage()&&hasWindowFocus();}
    private void pushSettings(){
        android.content.SharedPreferences p=OrganizerPush.prefs(this);OrganizerPush.channels(this);
        String status=!p.getBoolean("enabled",false)?"выключено":p.getString("binding","").isEmpty()?"нет регистрации":"фоновая проверка включена";
        new AlertDialog.Builder(this).setTitle("Уведомления Android · "+status).setItems(new String[]{p.getBoolean("enabled",false)?"Выключить Push":"Включить Push","Включить / проверить фоновую проверку","Пробное уведомление на телефоне","Категории уведомлений","Звуки и вибрация Android","Тихие часы","Системные разрешения"},(d,i)->{
            if(i==0){if(p.getBoolean("enabled",false)){p.edit().putBoolean("enabled",false).apply();++pushGeneration;OrganizerPush.clearBinding(this);pushRequest("disable",true);}else{p.edit().putBoolean("enabled",true).apply();requestNotificationPermission();pushRequest("register",true);}}
            else if(i==1)pushRequest("register",true);
            else if(i==2){if(!p.getBoolean("enabled",false)){toast("Сначала включите Push");return;}if(requestNotificationPermission())pushRequest("test",true);}
            else if(i==3){boolean[] values=new boolean[OrganizerPush.KEYS.length];for(int j=0;j<values.length;j++)values[j]=p.getBoolean("category_"+OrganizerPush.KEYS[j],true);new AlertDialog.Builder(this).setTitle("Категории Push").setMultiChoiceItems(OrganizerPush.LABELS,values,(a,j,v)->p.edit().putBoolean("category_"+OrganizerPush.KEYS[j],v).apply()).setPositiveButton("Готово",null).show();}
            else if(i==4)new AlertDialog.Builder(this).setTitle("Выберите категорию для звука").setItems(OrganizerPush.LABELS,(a,j)->startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,OrganizerPush.channel(OrganizerPush.KEYS[j])))).setNegativeButton("Отмена",null).show();
            else if(i==5){boolean quiet=p.getBoolean("quiet",false);new AlertDialog.Builder(this).setTitle("Тихие часы Push").setMessage(quiet?"Тихие часы включены. Уведомления в это время приходят без звука.":"Настройте интервал, когда уведомления будут приходить без звука.").setNeutralButton("Выключить",(a,b)->p.edit().putBoolean("quiet",false).apply()).setNegativeButton("Отмена",null).setPositiveButton("Настроить",(a,b)->{int start=p.getInt("start",1320),end=p.getInt("end",480);new TimePickerDialog(this,(v,h,m)->new TimePickerDialog(this,(v2,h2,m2)->p.edit().putBoolean("quiet",true).putInt("start",h*60+m).putInt("end",h2*60+m2).apply(),end/60,end%60,true).show(),start/60,start%60,true).show();}).show();}
            else startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));
        }).setNegativeButton("Закрыть",null).show();
    }
    private void pushRequest(String action,boolean report){
        android.content.SharedPreferences p=OrganizerPush.prefs(this);
        if("disable".equals(action)){LivePollWorker.stop(this);if(report)toast("Фоновая проверка отключена");return;}
        if(!onlinePage()||!unlocked||authenticating||origin==null){if(report)toast("Откройте онлайн-версию и войдите в аккаунт");return;}
        if(!p.getBoolean("enabled",false))return;
        String cookie=CookieManager.getInstance().getCookie(origin+"/live/poll");
        if(cookie==null||!cookie.contains("__Host-orgsession=")){OrganizerPush.clearBinding(this);if(report)toast("Войдите в аккаунт");return;}
        String digest=pushCookieDigest(cookie);
        if(!digest.equals(p.getString("cookieDigest",""))||!origin.equals(p.getString("server","")))OrganizerPush.clearBinding(this);
        p.edit().putString("cookieDigest",digest).putString("server",origin).putString("binding","poll").apply();
        CookieManager.getInstance().flush();LivePollWorker.schedule(this);
        if("test".equals(action)){OrganizerPush.show(this,"test",1);if(report)toast("Локальный тест отправлен");}
        else if(report)toast("Фоновая проверка включена (не чаще 15 минут)");
    }
    private String pushCookieDigest(String cookie){try{byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(cookie.getBytes(java.nio.charset.StandardCharsets.UTF_8));return android.util.Base64.encodeToString(hash,android.util.Base64.NO_WRAP);}catch(Exception e){return "";}}
    private void capturePush(Intent i){String c=i==null?null:i.getStringExtra("organizer_push_category");if("family".equals(c)||"private".equals(c))pushCategory="chat";else if("reminder".equals(c)||"birthday".equals(c))pushCategory="alerts";if(i!=null)i.removeExtra("organizer_push_category");}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);capturePush(i);if(pushCategory!=null&&unlocked&&!authenticating&&(!protectedEntry()||hasWindowFocus()))open(false);}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);updatePushVisibility();}

    private void notificationMenu(){
        android.content.SharedPreferences p=getSharedPreferences("reminder",MODE_PRIVATE);
        boolean enabled=p.getBoolean("enabled",false);
        String time=String.format(Locale.ROOT,"%02d:%02d",p.getInt("hour",8),p.getInt("minute",0));
        new AlertDialog.Builder(this).setTitle("Уведомления Android")
            .setItems(new String[]{(enabled?"Изменить время":"Включить ежедневное напоминание")+" · "+time,"Выключить напоминание","Пробное уведомление","Системные настройки уведомлений"},(d,i)->{
                if(i==0){new TimePickerDialog(this,(v,h,m)->{p.edit().putBoolean("enabled",true).putInt("hour",h).putInt("minute",m).apply();ReminderReceiver.schedule(this);requestNotificationPermission();},p.getInt("hour",8),p.getInt("minute",0),true).show();}
                else if(i==1){p.edit().putBoolean("enabled",false).apply();ReminderReceiver.schedule(this);}
                else if(i==2){if(requestNotificationPermission())ReminderReceiver.notifyNow(this);}
                else{Intent intent=new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName());startActivity(intent);}
            }).setNegativeButton("Закрыть",null).show();
    }
    private boolean requestNotificationPermission(){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFY_PERMISSION);return false;}return true;
    }


    static String normalizeOrigin(String raw) {
        String s = raw.trim();
        if (!s.contains("://")) s = "https://" + s;
        try {
            URI u = new URI(s);
            String host = u.getHost();
            String path = u.getRawPath();
            if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || u.getRawUserInfo() != null
                || u.getRawQuery() != null || u.getRawFragment() != null
                || (path != null && !path.isEmpty() && !path.equals("/") && !path.equals("/web") && !path.equals("/offline/") && !path.equals("/app"))
                || u.getPort() == 0 || u.getPort() > 65535) return null;
            return "https://" + host.toLowerCase(Locale.ROOT) + (u.getPort() == -1 || u.getPort() == 443 ? "" : ":" + u.getPort());
        } catch (Exception e) { return null; }
    }
    private boolean isSameOrigin(Uri u) {
        if (origin == null || u == null || !"https".equalsIgnoreCase(u.getScheme()) || u.getUserInfo() != null) return false;
        Uri base = Uri.parse(origin);
        return u.getHost() != null && u.getHost().equalsIgnoreCase(base.getHost())
                && (u.getPort() == -1 ? 443 : u.getPort()) == (base.getPort() == -1 ? 443 : base.getPort());
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        capturePush(getIntent());OrganizerPush.channels(this);
        cleanupCache(new java.io.File(getCacheDir(),"camera"));cleanupCache(new java.io.File(getCacheDir(),"share"));
        if(protectedEntry())getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        origin = normalizeOrigin(getPreferences(MODE_PRIVATE).getString("server", ""));
        offlineSelected = getPreferences(MODE_PRIVATE).getBoolean("offline", false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets a = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(a.left,a.top,a.right,a.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        web = new WebView(this);
        root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        WebView.setWebContentsDebuggingEnabled(false);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setUserAgentString(settings.getUserAgentString()+" OrganizerAndroid/5.7.3");
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                if (!r.isForMainFrame()) return false;
                Uri u=r.getUrl();
                if(isSameOrigin(u)) {
                    if ("/login".equals(u.getPath())) { ++pushGeneration; OrganizerPush.clearBinding(MainActivity.this); }
                    if ("/android-share".equals(u.getPath())) { shareDocument(u); return true; }
                    if ("/android-push-settings".equals(u.getPath())) { pushSettings(); return true; }
                    if ("/android-settings".equals(u.getPath())) { showConnectionMenu(); return true; }
                    if ("/offline/".equals(u.getPath())) {
                        if (!"android=1".equals(u.getQuery())) { open(true); return true; }
                        setOfflinePreference(true);
                    } else if ("/web".equals(u.getPath()) || "/login".equals(u.getPath())) setOfflinePreference(false);
                    return false;
                }
                if("https".equalsIgnoreCase(u.getScheme()) || "tg".equalsIgnoreCase(u.getScheme())) {
                    new AlertDialog.Builder(MainActivity.this).setTitle("Внешняя ссылка")
                        .setMessage(u.getScheme()+"://"+(u.getHost()==null?"":u.getHost())+"\nОткрыть вне Organizer?")
                        .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(d,b)->external(u)).show();
                }
                return true;
            }
            @Override public void onPageFinished(WebView w,String url){
                super.onPageFinished(w,url);Uri u=Uri.parse(url);if(!isSameOrigin(u))return;
                if("/login".equals(u.getPath())){++pushGeneration;OrganizerPush.clearBinding(MainActivity.this);}
                if("/web".equals(u.getPath())&&unlocked&&!authenticating){pushRequest("register",false);}
                updatePushVisibility();
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest r) {
                Uri u=r.getUrl();
                if (!"GET".equals(r.getMethod()) || !isSameOrigin(u) || !"android=1".equals(u.getQuery())) return null;
                String path=u.getPath(), asset, mime;
                if ("/offline/".equals(path)) { asset="offline/index.html"; mime="text/html"; }
                else if ("/offline/app.js".equals(path)) { asset="offline/app.js"; mime="application/javascript"; }
                else return null;
                try {
                    Map<String,String> headers=new HashMap<>();
                    headers.put("Cache-Control","no-store");headers.put("X-Content-Type-Options","nosniff");
                    headers.put("Content-Security-Policy","default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'");
                    return new WebResourceResponse(mime,"UTF-8",200,"OK",headers,getAssets().open(asset));
                } catch(IOException ex) { return null; }
            }
            @Override public void onReceivedError(WebView w, WebResourceRequest r, WebResourceError e) {
                if(!r.isForMainFrame() || !isSameOrigin(r.getUrl())) return;
                int code=e.getErrorCode();
                boolean net=code==ERROR_HOST_LOOKUP||code==ERROR_CONNECT||code==ERROR_TIMEOUT||code==ERROR_IO||(code==ERROR_UNKNOWN&&!hasNetwork());
                if(net && !"android=1".equals(r.getUrl().getQuery())) {
                    final String failed=r.getUrl().toString();
                    w.post(()->{if (failed.equals(w.getUrl()) || !isLocalOffline()) { toast("Нет связи с сервером. Открываю локальные записи."); open(true); }});
                } else toast("Не удалось открыть страницу. Настройки подключения доступны кнопкой «Назад».");
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (!isSameOrigin(Uri.parse(w.getUrl()==null?"":w.getUrl()))) {callback.onReceiveValue(null);return true;}
                if (pending!=null) finishPicker(null);
                pending=callback;
                pendingCamera=null;
                boolean images=false;
                for(String a:params.getAcceptTypes()) if(a!=null && (a.toLowerCase(Locale.ROOT).contains("image/")||a.toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp).*"))) images=true;
                if(params.isCaptureEnabled()&&images){launchPicker(params,true);return true;}
                if(images){new AlertDialog.Builder(MainActivity.this).setTitle("Добавить вложение")
                    .setItems(new String[]{"Выбрать файл или фото","Сделать фото"},(d,i)->launchPicker(params,i==1))
                    .setNegativeButton("Отмена",(d,b)->finishPicker(null)).setOnCancelListener(d->finishPicker(null)).show();}
                else launchPicker(params,false);
                return true;
            }
        });
        web.setDownloadListener((url,ua,cd,mime,len)-> {
            Uri u=Uri.parse(url);
            if(!"https".equalsIgnoreCase(u.getScheme())) { toast("Для этой выгрузки используйте веб-версию в браузере"); return; }
            new AlertDialog.Builder(this).setTitle("Открыть файл в браузере?")
                .setMessage("В браузере может потребоваться отдельный вход. Сеанс приложения не передаётся.")
                .setNegativeButton("Отмена",null).setPositiveButton("Открыть",(d,b)->external(u)).show();
        });
        ReminderReceiver.schedule(this);
        if(protectedEntry())authenticate();else unlocked();
    }
    private void cleanupCache(java.io.File dir){java.io.File[] files=dir.listFiles();if(files==null)return;for(java.io.File f:files){if(f.isDirectory())cleanupCache(f);if(System.currentTimeMillis()-f.lastModified()>86400000L)f.delete();}}
    private void finishPicker(Uri[] result){
        ValueCallback<Uri[]> cb=pending;pending=null;pendingCamera=null;
        if(cb!=null)cb.onReceiveValue(result);
    }
    private void launchPicker(WebChromeClient.FileChooserParams params,boolean camera){
        if(pending==null)return;
        try{
            Intent intent;
            if(camera){
                java.io.File dir=new java.io.File(getCacheDir(),"camera");if(!dir.exists()&&!dir.mkdirs())throw new IOException("cache");
                java.io.File file=java.io.File.createTempFile("photo-",".jpg",dir);
                pendingCamera=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".files",file);
                intent=new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
                intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT,pendingCamera);
                intent.setClipData(android.content.ClipData.newRawUri("photo",pendingCamera));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }else {
                Intent original=params.createIntent();
                intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
                String mime=original.getType();intent.setType(mime==null||!mime.contains("/")?"*/*":mime);
                String[] types=original.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
                if(types!=null&&types.length>0)intent.putExtra(Intent.EXTRA_MIME_TYPES,types);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,params.getMode()==WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            startActivityForResult(intent,PICK_FILE);
        }catch(Exception e){finishPicker(null);toast(camera?"Камера недоступна. Выберите фото из галереи.":"Не удалось открыть выбор файлов");}
    }
    private void shareDocument(Uri u){
        if(!isSameOrigin(u)||!unlocked)return;
        String id=u.getQueryParameter("id"),sc=u.getQueryParameter("scope"),name=u.getQueryParameter("name");
        if(id==null||!id.matches("[1-9][0-9]{0,15}")||!("personal".equals(sc)||"shared".equals(sc)))return;
        final String server=origin, cookie=CookieManager.getInstance().getCookie(server+"/api/v5");
        if(cookie==null){toast("Войдите в приложение снова");return;}
        final String safeName=(name==null?"document":name).replaceAll("[^\\p{L}\\p{N}._ -]","_");
        new AlertDialog.Builder(this).setTitle("Поделиться файлом?")
          .setMessage("Файл будет передан выбранному вами приложению.")
          .setNegativeButton("Отмена",null).setPositiveButton("Продолжить",(d,b)->new Thread(()->{
            javax.net.ssl.HttpsURLConnection conn=null;java.io.File target=null;
            try{
                conn=(javax.net.ssl.HttpsURLConnection)new java.net.URL(server+"/api/v5").openConnection();
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(15000);conn.setReadTimeout(30000);
                conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setRequestProperty("Cookie",cookie);
                conn.setRequestProperty("Origin",server);conn.setRequestProperty("Content-Type","application/json");
                byte[] payload=new org.json.JSONObject().put("op","viewFile5610").put("id",Long.parseLong(id)).put("scope",sc).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                try(java.io.OutputStream out=conn.getOutputStream()){out.write(payload);}
                if(conn.getResponseCode()!=200)throw new IOException("download");
                String type=conn.getContentType();if(type==null)type="application/octet-stream";type=type.split(";",2)[0];
                String ext=type.equals("application/pdf")?".pdf":type.equals("image/jpeg")?".jpg":type.equals("image/png")?".png":type.equals("image/webp")?".webp":"";
                String base=safeName.trim();if(base.isEmpty()||base.equals(".")||base.equals(".."))base="document";
                if(base.length()>100)base=base.substring(0,100);if(!ext.isEmpty()&&!base.toLowerCase(Locale.ROOT).endsWith(ext))base+=ext;
                java.io.File dir=new java.io.File(getCacheDir(),"share/"+java.util.UUID.randomUUID());if(!dir.mkdirs())throw new IOException("cache");
                target=new java.io.File(dir,base);
                try(java.io.InputStream in=conn.getInputStream();java.io.OutputStream out=new java.io.FileOutputStream(target)){byte[] buf=new byte[16384];int n;long size=0;while((n=in.read(buf))!=-1){size+=n;if(size>20000000)throw new IOException("limit");out.write(buf,0,n);}}
                final Uri file=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".files",target);final String mime=type;
                runOnUiThread(()->{if(isFinishing()||!server.equals(origin)||!unlocked||(protectedEntry()&&authenticating))return;Intent share=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);share.setClipData(android.content.ClipData.newRawUri("document",file));try{startActivity(Intent.createChooser(share,"Поделиться файлом"));}catch(Exception e){toast("Нет подходящего приложения");}});
            }catch(Exception e){if(target!=null)target.delete();runOnUiThread(()->toast("Не удалось загрузить файл для отправки"));}finally{if(conn!=null)conn.disconnect();}
          }).start()).show();
    }
    private boolean hasNetwork(){
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        if(cm==null)return false;
        Network n=cm.getActiveNetwork(); NetworkCapabilities cap=n==null?null:cm.getNetworkCapabilities(n);
        return cap!=null&&cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
    private boolean isLocalOffline(){String u=web.getUrl();return u!=null&&isSameOrigin(Uri.parse(u))&&"/offline/".equals(Uri.parse(u).getPath());}
    private void showConnectionMenu(){
        String[] items={"Онлайн-версия","Офлайн и синхронизация","Адрес сервера","Обновить страницу","Защита входа","Уведомления Android","Push Android","Закрыть приложение"};
        new AlertDialog.Builder(this).setTitle("Organizer · подключение").setItems(items,(d,i)->{
            if(i==0)open(false);else if(i==1)open(true);else if(i==2)chooseServer();else if(i==3)web.reload();else if(i==4)securityMenu();else if(i==5)notificationMenu();else if(i==6)pushSettings();else finish();
        }).setNegativeButton("Отмена",null).show();
    }
    private void setOfflinePreference(boolean offline){offlineSelected=offline;getPreferences(MODE_PRIVATE).edit().putBoolean("offline",offline).apply();}
    private void open(boolean offline) {
        if(origin==null){chooseServer();return;}
        setOfflinePreference(offline);
        String path=offline?"/offline/?android=1":"/web";if(!offline&&pushCategory!=null){path+="?push="+pushCategory;pushCategory=null;}web.loadUrl(origin+path);
    }
    private void chooseServer(){
        EditText input=new EditText(this);
        input.setSingleLine(true); input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://ваш-worker.workers.dev"); if(origin!=null)input.setText(origin);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Адрес сервера Organizer")
                .setMessage("Только HTTPS. Используйте свой доверенный сервер. При смене адреса локальные данные не переносятся автоматически. Сначала синхронизируйте или экспортируйте их в браузере.")
                .setView(input).setNegativeButton("Отмена",null).setPositiveButton("Подключить",null).create();
        dialog.setOnShowListener(x->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String next=normalizeOrigin(input.getText().toString());
            if(next==null){input.setError("Введите корректный HTTPS-адрес");return;}
            if(!next.equals(origin)){++pushGeneration;OrganizerPush.clearBinding(this);web.clearHistory();}
            origin=next; getPreferences(MODE_PRIVATE).edit().putString("server",origin).apply();dialog.dismiss();open(false);
        }));dialog.show();
    }
    private void external(Uri u){try{startActivity(new Intent(Intent.ACTION_VIEW,u));}catch(ActivityNotFoundException e){toast("Нет подходящего приложения");}}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==UNLOCK){if(resultCode==RESULT_OK)unlocked();else unlockFailed();return;}
        if(requestCode==104){if(resultCode==RESULT_OK){getPreferences(MODE_PRIVATE).edit().putBoolean("deviceLock",false).apply();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);}return;}
        if(requestCode==PICK_FILE&&pending!=null){
            Uri[] result=resultCode==RESULT_OK&&pendingCamera!=null?new Uri[]{pendingCamera}:WebChromeClient.FileChooserParams.parseResult(resultCode,data);
            if(result!=null) for(Uri u:result) if(u==null||!"content".equals(u.getScheme())){result=null;break;}
            if(pendingCamera!=null)revokeUriPermission(pendingCamera,Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
            finishPicker(result);
        }
    }
    @Override protected void onPause(){super.onPause();OrganizerPush.visibleOnline=false;backgroundAt=SystemClock.elapsedRealtime();if(protectedEntry()&&web!=null)web.setVisibility(View.INVISIBLE);CookieManager.getInstance().flush();}
    @Override protected void onResume(){super.onResume();if(web==null||authenticating)return;if(protectedEntry()&&(!unlocked||(backgroundAt>0&&SystemClock.elapsedRealtime()-backgroundAt>=60000)))authenticate();else if(unlocked){web.setVisibility(View.VISIBLE);if(pushCategory!=null)open(false);else if(onlinePage())pushRequest("register",false);updatePushVisibility();}}

    @Override public void onBackPressed(){if(web!=null&&!isLocalOffline()&&web.canGoBack())web.goBack();else showConnectionMenu();}
    @Override protected void onDestroy(){OrganizerPush.visibleOnline=false;if(pending!=null){pending.onReceiveValue(null);pending=null;}if(web!=null)web.destroy();super.onDestroy();}
}
