package ai.jarvis.mobile;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.speech.*;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class AlwaysOnVoiceService extends Service {
    private static final String TAG="JarvisVoice";
    private static final String CHANNEL="jarvis_voice";
    private static final int NOTIFICATION_ID=7412;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private PowerManager.WakeLock wakeLock;
    private boolean running=false, speaking=false, awaitingCommand=false;
    private final Runnable commandTimeout=()->{if(awaitingCommand){awaitingCommand=false;say("Время ожидания команды истекло, сэр.");}};
    private final Handler handler=new Handler(Looper.getMainLooper());

    @Override public void onCreate(){
        super.onCreate();
        createChannel();
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Jarvis:VoiceWakeLock");
        wakeLock.acquire();
        tts=new TextToSpeech(this,status->{if(status==TextToSpeech.SUCCESS){tts.setLanguage(new Locale("ru","RU"));}});
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null && "STOP".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        Notification n=buildNotification();
        if(Build.VERSION.SDK_INT>=29) startForeground(NOTIFICATION_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(NOTIFICATION_ID,n);
        if(!running){running=true;startRecognition();}
        return START_STICKY;
    }
    private void createChannel(){
        if(Build.VERSION.SDK_INT>=26){NotificationChannel ch=new NotificationChannel(CHANNEL,"J.A.R.V.I.S. — голосовой режим",NotificationManager.IMPORTANCE_LOW);ch.setDescription("Постоянное голосовое прослушивание по вашей команде");getSystemService(NotificationManager.class).createNotificationChannel(ch);}
    }
    private Notification buildNotification(){
        Intent stop=new Intent(this,AlwaysOnVoiceService.class).setAction("STOP");
        PendingIntent pi=PendingIntent.getService(this,7413,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("J.A.R.V.I.S. слушает").setContentText("Скажите «Джарвис» и затем команду. Нажмите, чтобы остановить.").setOngoing(true).addAction(android.R.drawable.ic_media_pause,"Остановить",pi).build();
    }
    private void startRecognition(){
        if(!running||speaking)return;
        try{
            if(recognizer!=null){recognizer.destroy();recognizer=null;}
            if(!SpeechRecognizer.isRecognitionAvailable(this)){Log.e(TAG,"Speech recognition unavailable");handler.postDelayed(this::startRecognition,5000);return;}
            if(Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) recognizer=SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            else recognizer=SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener(){
                public void onReadyForSpeech(Bundle p){}
                public void onBeginningOfSpeech(){}
                public void onRmsChanged(float r){}
                public void onBufferReceived(byte[] b){}
                public void onEndOfSpeech(){}
                public void onError(int e){if(running&&!speaking)handler.postDelayed(AlwaysOnVoiceService.this::startRecognition,900);}
                public void onResults(Bundle b){ArrayList<String> a=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);if(a!=null&&!a.isEmpty())handlePhrase(a.get(0));else restart();}
                public void onPartialResults(Bundle b){}
                public void onEvent(int t,Bundle p){}
            });
            Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,5);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,1500);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,900);
            recognizer.startListening(i);
        }catch(Exception e){Log.e(TAG,"recognition start failed",e);handler.postDelayed(this::startRecognition,2500);}
    }
    private void handlePhrase(String phrase){
        String p=phrase==null?"":phrase.trim();
        String low=p.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        int at=low.indexOf("джарвис");
        int en=low.indexOf("jarvis");
        if(at<0 || (en>=0&&en<at))at=en;
        String command;
        if(at>=0){
            awaitingCommand=false;
            handler.removeCallbacks(commandTimeout);
            command=p.substring(Math.min(p.length(),at+(at==en?6:7))).trim();
            command=command.replaceFirst("^[,.:;\\s]+","");
        } else if(awaitingCommand){
            awaitingCommand=false;
            handler.removeCallbacks(commandTimeout);
            command=p;
        } else {restart();return;}
        if(command.isEmpty()){
            awaitingCommand=true;
            handler.removeCallbacks(commandTimeout);
            handler.postDelayed(commandTimeout,12000);
            say("Слушаю команду, сэр.");
            return;
        }
        final String text=command;
        new Thread(()->askServer(text)).start();
    }
    private void askServer(String question){
        String answer;
        try{
            URL url=new URL("https://jarvis-ai-2xrb.onrender.com/api/chat");
            HttpURLConnection c=(HttpURLConnection)url.openConnection();
            c.setRequestMethod("POST");c.setConnectTimeout(15000);c.setReadTimeout(60000);c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            JSONObject body=new JSONObject();body.put("message",question);body.put("history",new JSONArray());body.put("research",false);body.put("voice",true);
            try(OutputStream os=c.getOutputStream()){os.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            int status=c.getResponseCode();
            InputStream in=status>=200&&status<300?c.getInputStream():c.getErrorStream();
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();byte[] chunk=new byte[8192];int count;while((count=in.read(chunk))!=-1)buffer.write(chunk,0,count);String raw=buffer.toString("UTF-8");
            if(!raw.isEmpty()&&raw.trim().startsWith("{")){
                JSONObject json=new JSONObject(raw);
                answer=json.optString("answer",json.optString("error","Не удалось получить ответ."));
            } else if(raw.contains("data:")){
                StringBuilder out=new StringBuilder();
                for(String line:raw.split("\\r?\\n")) if(line.startsWith("data:")){
                    String d=line.substring(5).trim();if("[DONE]".equals(d))continue;
                    try{JSONObject j=new JSONObject(d);String piece=j.optJSONObject("choices")!=null?j.getJSONArray("choices").getJSONObject(0).optJSONObject("delta").optString("content",""):"";out.append(piece);}catch(Exception ignored){}
                }
                answer=out.length()>0?out.toString():raw.trim();
            } else answer=raw.trim().isEmpty()?"Сервис не вернул ответ.":raw.trim();
            c.disconnect();
        }catch(Exception e){Log.e(TAG,"API request failed",e);answer="Не удалось связаться с сервером. Проверьте интернет."; }
        final String result=answer;
        handler.post(()->say(result));
    }
    private void say(String text){
        speaking=true;
        if(tts!=null){
            tts.setSpeechRate(1.0f);
            Bundle params=new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,1.0f);
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_PAN,0.0f);
            tts.speak(text,TextToSpeech.QUEUE_FLUSH,params,"jarvis-answer");
            handler.postDelayed(()->{speaking=false;restart();},Math.min(60000,Math.max(4500,text.length()*85L)));
        }
        else {speaking=false;restart();}
    }
    private void restart(){if(running&&!speaking)handler.postDelayed(this::startRecognition,500);}
    @Override public void onDestroy(){
        running=false;handler.removeCallbacksAndMessages(null);
        if(recognizer!=null){recognizer.cancel();recognizer.destroy();recognizer=null;}
        if(tts!=null){tts.stop();tts.shutdown();tts=null;}
        if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();
        stopForeground(true);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
