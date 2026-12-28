package ai.jarvis.mobile;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.webkit.PermissionRequest;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int AUDIO_PERMISSION_REQUEST = 4102;
    private static final int FILE_CHOOSER_REQUEST = 4103;
    private static final int CALL_PERMISSION_REQUEST = 4104;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 4105;
    private static final int LOCATION_PERMISSION_REQUEST = 4106;
    private android.webkit.GeolocationPermissions.Callback pendingGeoCallback;
    private String pendingGeoOrigin;
    private WebView web;
    private PermissionRequest pendingAudioRequest;
    private ValueCallback<Uri[]> pendingFileCallback;
    private Uri pendingCameraUri;
    private boolean startVoiceAfterPermission=false;
    private boolean startVoiceAfterCallPermission=false;
    private boolean startVoiceAfterNotificationPermission=false;
    private boolean continueAfterBatteryDialog=false;
    private String pendingCallContact=null;
    private TextToSpeech nativeTts;
    private boolean nativeTtsReady=false;
    private String pendingNativeSpeech=null;
    private final Handler voiceStartHandler=new Handler(Looper.getMainLooper());
    private final Runnable voiceStartTimeout=()->{ if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false,'Android не подтвердил запуск голосовой службы за 20 секунд. Проверьте разрешение микрофона и службу распознавания речи Android, затем нажмите запуск ещё раз.')",null); };
    private final BroadcastReceiver voiceStatusReceiver=new BroadcastReceiver(){
        @Override public void onReceive(android.content.Context context,Intent intent){
            if(intent==null||web==null)return;
            boolean active=intent.getBooleanExtra("active",false);
            voiceStartHandler.removeCallbacks(voiceStartTimeout);
            String status=intent.getStringExtra("status");
            web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged("+active+","+org.json.JSONObject.quote(status==null?"":status)+")",null);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new JarvisBridge(),"JarvisNative");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pendingFileCallback != null) pendingFileCallback.onReceiveValue(null);
                pendingFileCallback = callback; openImagePicker(); return true;
            }
            @Override public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback callback) {
                runOnUiThread(() -> {
                    if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED ||
                       checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        callback.invoke(origin,true,false);
                    } else {
                        pendingGeoOrigin=origin;
                        pendingGeoCallback=callback;
                        requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION},LOCATION_PERMISSION_REQUEST);
                    }
                });
            }
            @Override public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean asksForAudio=false;
                    for(String resource:request.getResources()) if(PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) asksForAudio=true;
                    if(!asksForAudio){request.deny();return;}
                    if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                        request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    else {pendingAudioRequest=request;requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},AUDIO_PERMISSION_REQUEST);}
                });
            }
        });
        setContentView(web);
        IntentFilter voiceFilter=new IntentFilter("ai.jarvis.mobile.VOICE_STATUS");
        if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(voiceStatusReceiver,voiceFilter,android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(voiceStatusReceiver,voiceFilter);
        nativeTts=new TextToSpeech(this,status->runOnUiThread(()->{
            if(status==TextToSpeech.SUCCESS&&nativeTts!=null){
                int language=nativeTts.setLanguage(new Locale("ru","RU"));
                nativeTtsReady=language!=TextToSpeech.LANG_MISSING_DATA&&language!=TextToSpeech.LANG_NOT_SUPPORTED;
                if(nativeTtsReady&&pendingNativeSpeech!=null){String pending=pendingNativeSpeech;pendingNativeSpeech=null;speakNative(pending,1f,1f,1f);}
            }
        }));
        web.loadUrl("file:///android_asset/index.html");
    }

    private class JarvisBridge {
        @JavascriptInterface public void speak(String text,float rate,float pitch,float volume){runOnUiThread(()->speakNative(text,rate,pitch,volume));}
        @JavascriptInterface public void stopSpeaking(){runOnUiThread(()->{if(nativeTts!=null)nativeTts.stop();pendingNativeSpeech=null;});}
        @JavascriptInterface public boolean isNativeTtsAvailable(){return nativeTts!=null;}
        @JavascriptInterface public void setOfflineMode(boolean enabled){getSharedPreferences("jarvis_settings",MODE_PRIVATE).edit().putBoolean("offline_mode",enabled).apply();}
        @JavascriptInterface public void startAlwaysOn(){runOnUiThread(()->{
            if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                startVoiceAfterPermission=true;
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},AUDIO_PERMISSION_REQUEST);
            } else requestNotificationPermissionThenStart();
        });}
        @JavascriptInterface public String getInstalledApps(){
            try{
                org.json.JSONArray apps=new org.json.JSONArray();
                android.content.pm.PackageManager pm=getPackageManager();
                java.util.List<android.content.pm.ApplicationInfo> installed=pm.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA);
                for(android.content.pm.ApplicationInfo app:installed){
                    Intent launch=pm.getLaunchIntentForPackage(app.packageName);
                    if(launch==null)continue;
                    org.json.JSONObject item=new org.json.JSONObject();
                    item.put("name",pm.getApplicationLabel(app).toString());
                    item.put("packageName",app.packageName);
                    apps.put(item);
                }
                return apps.toString();
            }catch(Exception e){android.util.Log.e("JarvisApps","Cannot list apps",e);return "[]";}
        }
        @JavascriptInterface public boolean openApp(String requestedName){
            if(requestedName==null||requestedName.trim().isEmpty())return false;
            String wanted=normalizeAppName(requestedName);
            android.content.pm.PackageManager pm=getPackageManager();
            android.content.pm.ApplicationInfo best=null;int bestScore=0;
            for(android.content.pm.ApplicationInfo app:pm.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)){
                Intent launch=pm.getLaunchIntentForPackage(app.packageName);if(launch==null)continue;
                String label=pm.getApplicationLabel(app).toString();
                String candidate=normalizeAppName(label);
                String pkg=normalizeAppName(app.packageName.substring(app.packageName.lastIndexOf('.')+1));
                int score=0;
                if(candidate.equals(wanted)||pkg.equals(wanted))score=100;
                else if(candidate.contains(wanted)||wanted.contains(candidate)||pkg.contains(wanted)||wanted.contains(pkg))score=70;
                if(app.packageName.equals("com.google.android.youtube")&&wanted.equals("youtube"))score=120;
                if(app.packageName.equals("com.zhiliaoapp.musically")&&wanted.equals("tiktok"))score=120;
                if(score>bestScore){bestScore=score;best=app;}
            }
            if(best==null||bestScore<60){speakNative("Не нашёл установленное приложение: "+requestedName,1f,1f,1f);return false;}
            try{Intent launch=pm.getLaunchIntentForPackage(best.packageName);launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(launch);return true;}
            catch(Exception e){android.util.Log.e("JarvisApps","Cannot launch "+best.packageName,e);speakNative("Не удалось открыть приложение.",1f,1f,1f);return false;}
        }
        @JavascriptInterface public boolean setAlarm(int hour,int minute){
            if(hour<0||hour>23||minute<0||minute>59)return false;
            runOnUiThread(()->{
                try{
                    Intent alarm=new Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_HOUR,hour);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_MINUTES,minute);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI,true);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE,"J.A.R.V.I.S.");
                    if(alarm.resolveActivity(getPackageManager())!=null)startActivity(alarm);
                    else speakNative("На устройстве не найдено приложение часов для установки будильника.",1f,1f,1f);
                }catch(Exception e){android.util.Log.e("JarvisAlarm","Cannot set alarm",e);speakNative("Не удалось установить будильник через приложение часов.",1f,1f,1f);}
            });
            return true;
        }
        @JavascriptInterface public void callContact(String name){
            runOnUiThread(()->{
                if(name==null||name.trim().isEmpty())return;
                if(checkSelfPermission(android.Manifest.permission.READ_CONTACTS)!=android.content.pm.PackageManager.PERMISSION_GRANTED ||
                   checkSelfPermission(android.Manifest.permission.CALL_PHONE)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                    pendingCallContact=name.trim();
                    requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS,android.Manifest.permission.CALL_PHONE},CALL_PERMISSION_REQUEST);
                    return;
                }
                performContactCall(name.trim());
            });
        }
        @JavascriptInterface public void openSherlockNumber(String value){
            runOnUiThread(()->{
                String digits=value==null?"":value.replaceAll("\\D","");
                if(digits.length()<7||digits.length()>15){speakNative("Проверьте номер телефона.",1f,1f,1f);return;}
                try{
                    android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Номер телефона",digits));
                    String encoded=java.net.URLEncoder.encode(digits,"UTF-8");
                    Uri telegramUri=Uri.parse("tg://resolve?domain=cyberf6623wbot&text="+encoded);
                    Intent intent=new Intent(Intent.ACTION_VIEW,telegramUri);
                    try{
                        startActivity(intent);
                    }catch(android.content.ActivityNotFoundException noTelegramHandler){
                        String fallback="https://t.me/cyberf6623wbot?text="+encoded;
                        startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(fallback)));
                    }
                }catch(Exception e){android.util.Log.e("JarvisVoice","Cannot open Sherlock bot",e);speakNative("Не удалось открыть Telegram.",1f,1f,1f);}
            });
        }
        @JavascriptInterface public void stopAlwaysOn(){runOnUiThread(()->{
            boolean stopped=stopService(new Intent(MainActivity.this,AlwaysOnVoiceService.class));
            if(!stopped&&web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false,'Фоновая служба уже остановлена.')",null);
        });}
        @JavascriptInterface public boolean isAlwaysOnRunning(){
            android.app.ActivityManager manager=(android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);
            if(manager!=null)for(android.app.ActivityManager.RunningServiceInfo info:manager.getRunningServices(Integer.MAX_VALUE)){
                if(AlwaysOnVoiceService.class.getName().equals(info.service.getClassName()))return true;
            }
            return false;
        }
    }
    private String normalizeContactSearch(String value){
        String v=value==null?"":value.toLowerCase(new Locale("ru","RU")).replace("ё","е").replaceAll("[^\\p{L}\\p{N}]","");
        // Normalize common dative forms heard in commands like «позвони Вове».
        switch(v){
            case "вове": return "вова";
            case "диме": return "дима";
            case "саше": return "саша";
            case "паше": return "паша";
            case "мише": return "миша";
            case "геше": return "геша";
            case "леше": return "леша";
            case "андрею": return "андрей";
            case "сергею": return "сергей";
            case "алексею": return "алексей";
            case "евгению": return "евгений";
            case "валерию": return "валерий";
            case "василию": return "василий";
            case "лаврентию": return "лаврентий";
        }
        if(v.matches("мам.*"))return "мама";
        if(v.matches("пап.*"))return "папа";
        if(v.matches("бабуш.*|бабул.*"))return "бабушка";
        if(v.matches("дедуш.*|дедул.*"))return "дедушка";
        return v;
    }
    private void performContactCall(String name){
        android.database.Cursor cursor=null;
        try{
            String cleaned=name==null?"":name.toLowerCase(new Locale("ru","RU")).replace("ё","е")
                .replaceFirst("^(моей|моему|мою|моего|моим|мой|моя)\\s+","")
                .replaceFirst("^(?:контакту|контакт)\\s+","").trim();
            String wanted=normalizeContactSearch(cleaned);
            if(wanted.isEmpty()){speakNative("Скажите имя контакта ещё раз.",1f,1f,1f);return;}
            cursor=getContentResolver().query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                null,null,android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME+" COLLATE LOCALIZED ASC");
            String number=null;String matchedName=null;String partialNumber=null;String partialName=null;
            if(cursor!=null){
                while(cursor.moveToNext()){
                    String display=cursor.getString(0), candidateNumber=cursor.getString(1);
                    String candidate=normalizeContactSearch(display);
                    if(candidateNumber==null||candidateNumber.trim().isEmpty())continue;
                    if(candidate.equals(wanted)){matchedName=display;number=candidateNumber;break;}
                    if(partialNumber==null&&(candidate.startsWith(wanted)||wanted.startsWith(candidate)||candidate.contains(wanted))){
                        partialName=display;partialNumber=candidateNumber;
                    }
                }
            }
            if(number==null){number=partialNumber;matchedName=partialName;}
            if(number==null||number.trim().isEmpty()){
                speakNative("Не нашёл контакт "+name+". Проверьте, как он записан в телефонной книге.",1f,1f,1f);return;
            }
            android.util.Log.i("JarvisContacts","Matched contact: "+matchedName);
            Intent call=new Intent(Intent.ACTION_CALL,Uri.parse("tel:"+Uri.encode(number)));
            startActivity(call);
        }catch(SecurityException e){speakNative("Нет разрешения на звонки. Разрешите доступ к контактам и телефону.",1f,1f,1f);}
        catch(Exception e){android.util.Log.e("JarvisContacts","Contact call failed",e);speakNative("Не удалось позвонить контакту.",1f,1f,1f);}
        finally{if(cursor!=null)cursor.close();}
    }
    private String normalizeAppName(String value){
        return value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    private void speakNative(String text,float rate,float pitch,float volume){
        if(text==null||text.trim().isEmpty())return;
        if(!nativeTtsReady||nativeTts==null){pendingNativeSpeech=text;return;}
        nativeTts.setSpeechRate(Math.max(0.7f,Math.min(1.3f,rate)));
        nativeTts.setPitch(Math.max(0.7f,Math.min(1.3f,pitch)));
        Bundle params=new Bundle();params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,Math.max(0f,Math.min(1f,volume)));
        nativeTts.speak(text,TextToSpeech.QUEUE_FLUSH,params,"jarvis-"+System.currentTimeMillis());
    }
    private void requestNotificationPermissionThenStart(){
        // HiOS aggressively suspends background microphone work unless the user
        // explicitly exempts JARVIS from battery optimization.
        if(android.os.Build.VERSION.SDK_INT>=23){
            android.os.PowerManager pm=(android.os.PowerManager)getSystemService(POWER_SERVICE);
            if(pm!=null&&!pm.isIgnoringBatteryOptimizations(getPackageName())){
                try{
                    continueAfterBatteryDialog=true;
                    Intent battery=new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:"+getPackageName()));
                    startActivity(battery);
                    return;
                }catch(Exception e){
                    android.util.Log.w("JarvisVoice","Battery optimization prompt unavailable",e);
                    continueAfterBatteryDialog=false;
                }
            }
        }
        continueAfterNotificationPermissionThenStart();
    }
    private void continueAfterNotificationPermissionThenStart(){
        if(android.os.Build.VERSION.SDK_INT>=33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            startVoiceAfterNotificationPermission=true;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFICATION_PERMISSION_REQUEST);
        } else launchVoiceService();
    }
    @Override protected void onResume(){
        super.onResume();
        if(continueAfterBatteryDialog){
            continueAfterBatteryDialog=false;
            continueAfterNotificationPermissionThenStart();
        }
    }
    private void startVoiceService(){
        // Continuous speech recognition needs the microphone only.
        // Contacts and phone permissions are requested only for calling features.
        startVoiceAfterPermission=false;
        startVoiceAfterCallPermission=false;
        requestNotificationPermissionThenStart();
    }
    private void launchVoiceService(){
        startVoiceAfterCallPermission=false;
        try {
            if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                showVoiceStartError("Android не выдал разрешение на микрофон. Откройте настройки приложения → Разрешения → Микрофон.");
                return;
            }
            voiceStartHandler.removeCallbacks(voiceStartTimeout);
            // Set the pending UI state before starting the service. Its status broadcast
            // can arrive immediately; doing this in the opposite order overwrote the
            // real service status with a stale "starting" message.
            if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged(false,'Запускаю фоновое прослушивание…')",null);
            Intent intent=new Intent(this,AlwaysOnVoiceService.class);
            if(android.os.Build.VERSION.SDK_INT>=android.os.Build.VERSION_CODES.O)startForegroundService(intent);else startService(intent);
            voiceStartHandler.postDelayed(voiceStartTimeout,20000);
        } catch(SecurityException e) {
            android.util.Log.e("JarvisVoice","Foreground service security exception",e);
            showVoiceStartError("Android запретил запуск микрофона в фоне. Разрешите микрофон и запуск фоновой службы в настройках приложения.");
        } catch(IllegalStateException e) {
            android.util.Log.e("JarvisVoice","Foreground service state exception",e);
            showVoiceStartError("Android не разрешил запуск службы сейчас. Откройте J.A.R.V.I.S. на экране и повторите запуск.");
        } catch(Exception e) {
            android.util.Log.e("JarvisVoice","Cannot start voice service",e);
            showVoiceStartError("Не удалось запустить голосовую службу: "+e.getClass().getSimpleName());
        }
    }
    private void showVoiceStartError(String message){
        if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false,"+org.json.JSONObject.quote(message)+")",null);
    }

    private void openImagePicker() {
        Intent gallery=new Intent(Intent.ACTION_GET_CONTENT);gallery.addCategory(Intent.CATEGORY_OPENABLE);gallery.setType("image/*");
        Intent chooser=Intent.createChooser(gallery,"Сфотографировать или выбрать фото");
        Intent camera=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if(camera.resolveActivity(getPackageManager())!=null)try{
            ContentValues values=new ContentValues();values.put(MediaStore.Images.Media.DISPLAY_NAME,"jarvis-task-"+System.currentTimeMillis()+".jpg");values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
            pendingCameraUri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            if(pendingCameraUri!=null){camera.putExtra(MediaStore.EXTRA_OUTPUT,pendingCameraUri);camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,new Intent[]{camera});}
        }catch(Exception ignored){pendingCameraUri=null;}
        try{startActivityForResult(chooser,FILE_CHOOSER_REQUEST);}catch(Exception error){finishFileChooser(null);}
    }
    private void finishFileChooser(Uri[] result){
        if(pendingFileCallback!=null){pendingFileCallback.onReceiveValue(result);pendingFileCallback=null;}
        if(result==null&&pendingCameraUri!=null)try{getContentResolver().delete(pendingCameraUri,null,null);}catch(Exception ignored){}
        pendingCameraUri=null;
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==FILE_CHOOSER_REQUEST){Uri selected=null;if(resultCode==RESULT_OK){if(data!=null&&data.getData()!=null)selected=data.getData();else selected=pendingCameraUri;}finishFileChooser(selected==null?null:new Uri[]{selected});}
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==LOCATION_PERMISSION_REQUEST){
            boolean granted=checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(pendingGeoCallback!=null){
                pendingGeoCallback.invoke(pendingGeoOrigin,granted,false);
                pendingGeoCallback=null;
                pendingGeoOrigin=null;
            }
            if(!granted) speakNative("Доступ к местоположению не предоставлен. Разрешите геолокацию в настройках Android.",1f,1f,1f);
            return;
        }
        if(requestCode==CALL_PERMISSION_REQUEST){
            boolean contactsGranted=checkSelfPermission(android.Manifest.permission.READ_CONTACTS)==android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean callGranted=checkSelfPermission(android.Manifest.permission.CALL_PHONE)==android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(contactsGranted&&callGranted){
                if(pendingCallContact!=null){String name=pendingCallContact;pendingCallContact=null;performContactCall(name);}
                else if(startVoiceAfterCallPermission){startVoiceAfterCallPermission=false;requestNotificationPermissionThenStart();}
            }else{
                pendingCallContact=null;startVoiceAfterCallPermission=false;
                speakNative("Для звонков нужны разрешения Контакты и Телефон.",1f,1f,1f);
            }
            return;
        }
        if(requestCode==NOTIFICATION_PERMISSION_REQUEST){
            startVoiceAfterNotificationPermission=false;
            // Android allows foreground microphone services even if notification permission is denied.
            launchVoiceService();
            return;
        }
        if(requestCode==AUDIO_PERMISSION_REQUEST){
            boolean granted=grantResults.length>0&&grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(pendingAudioRequest!=null){PermissionRequest request=pendingAudioRequest;pendingAudioRequest=null;if(granted)request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});else request.deny();}
            if(startVoiceAfterPermission){if(granted)startVoiceService();else if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false,'Доступ к микрофону не предоставлен')",null);}
        }
    }
    @Override protected void onDestroy(){voiceStartHandler.removeCallbacksAndMessages(null);try{unregisterReceiver(voiceStatusReceiver);}catch(Exception ignored){}if(nativeTts!=null){nativeTts.stop();nativeTts.shutdown();nativeTts=null;}super.onDestroy();}
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
}
