package ai.jarvis.mobile;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.webkit.PermissionRequest;

public class MainActivity extends Activity {
    private static final int AUDIO_PERMISSION_REQUEST = 4102;
    private static final int FILE_CHOOSER_REQUEST = 4103;
    private static final int CALL_PERMISSION_REQUEST = 4104;
    private WebView web;
    private PermissionRequest pendingAudioRequest;
    private ValueCallback<Uri[]> pendingFileCallback;
    private Uri pendingCameraUri;
    private boolean startVoiceAfterPermission=false;
    private boolean startVoiceAfterCallPermission=false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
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
        web.loadUrl("file:///android_asset/index.html");
    }

    private class JarvisBridge {
        @JavascriptInterface public void startAlwaysOn(){runOnUiThread(()->{
            if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                startVoiceAfterPermission=true;
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},AUDIO_PERMISSION_REQUEST);
            } else startVoiceService();
        });}
        @JavascriptInterface public void stopAlwaysOn(){runOnUiThread(()->{
            stopService(new Intent(MainActivity.this,AlwaysOnVoiceService.class));
            if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false)",null);
        });}
    }
    private void startVoiceService(){
        startVoiceAfterPermission=false;
        boolean contacts=checkSelfPermission(android.Manifest.permission.READ_CONTACTS)==android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean calls=checkSelfPermission(android.Manifest.permission.CALL_PHONE)==android.content.pm.PackageManager.PERMISSION_GRANTED;
        if(!contacts||!calls){
            startVoiceAfterCallPermission=true;
            requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS,android.Manifest.permission.CALL_PHONE},CALL_PERMISSION_REQUEST);
            return;
        }
        launchVoiceService();
    }
    private void launchVoiceService(){
        startVoiceAfterCallPermission=false;
        Intent intent=new Intent(this,AlwaysOnVoiceService.class);
        if(android.os.Build.VERSION.SDK_INT>=android.os.Build.VERSION_CODES.O)startForegroundService(intent);else startService(intent);
        if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(true)",null);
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
        if(requestCode==CALL_PERMISSION_REQUEST){
            startVoiceAfterCallPermission=false;
            launchVoiceService();
            return;
        }
        if(requestCode==AUDIO_PERMISSION_REQUEST){
            boolean granted=grantResults.length>0&&grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED;
            if(pendingAudioRequest!=null){PermissionRequest request=pendingAudioRequest;pendingAudioRequest=null;if(granted)request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});else request.deny();}
            if(startVoiceAfterPermission){if(granted)startVoiceService();else if(web!=null)web.evaluateJavascript("window.jarvisBackgroundVoiceChanged&&window.jarvisBackgroundVoiceChanged(false,'Доступ к микрофону не предоставлен')",null);}
        }
    }
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
}
