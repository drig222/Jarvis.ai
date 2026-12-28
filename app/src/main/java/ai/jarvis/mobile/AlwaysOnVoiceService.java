package ai.jarvis.mobile;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.Manifest;
import android.provider.ContactsContract;
import android.media.AudioAttributes;
import android.media.AudioManager;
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
    private boolean running=false, speaking=false, awaitingCommand=false, ttsReady=false, awaitingSherlockNumber=false;
    private boolean recognitionReady=false;
    private BroadcastReceiver screenReceiver;
    private String pendingSpeech=null;
    private final ArrayList<String> ttsEngineNames=new ArrayList<>();
    private int ttsEngineIndex=0, ttsInitGeneration=0;
    private volatile boolean stopAfterSpeech=false;
    private final Runnable ttsInitTimeout=()->{
        if(!ttsReady){
            Log.e(TAG,"TTS initialization timed out");
            if(ttsEngineIndex<ttsEngineNames.size()){
                notifyStatus("Перезапускаю голосовой движок Android…");
                tryNextTtsEngine();
            }else{
                speaking=false;
                pendingSpeech=null;
                notifyStatus("Русский голос Android не запустился. Проверьте системное приложение «Преобразование текста в речь» и установите русский голос.");
                if(stopAfterSpeech)stopSelf();else restart();
            }
        }
    };
    private final Runnable ttsSpeakWatchdog=()->{
        if(running&&speaking){
            Log.e(TAG,"TTS utterance timed out");
            speaking=false;
            try{if(tts!=null)tts.stop();}catch(Exception ignored){}
            notifyStatus("Озвучивание зависло. Перезапускаю прослушивание…");
            if(stopAfterSpeech)stopSelf();else restart();
        }
    };
    private final JSONArray chatHistory=new JSONArray();
    private final ArrayList<PhoneMatch> pendingCallMatches=new ArrayList<>();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable conversationTimeout=()->{awaitingCommand=false;Log.i(TAG,"Voice conversation session expired; waiting for wake word");};

    private boolean ttsInitializationStarted=false;
    private volatile String lastPartialTranscript="";
    private volatile boolean phraseHandled=false;
    private final Runnable recognitionWatchdog=()->{
        if(running&&!speaking&&recognizer!=null&&!phraseHandled){
            Log.w(TAG,"Recognition watchdog: speech session timed out");
            // Silent recovery; no transient error on screen.
            try{recognizer.cancel();recognizer.destroy();}catch(Exception ignored){}
            recognizer=null;
            handler.postDelayed(this::startRecognition,250);
        }
    };
    private final Runnable recognitionResultWatchdog=()->{
        if(running&&!speaking&&recognizer!=null&&!phraseHandled){
            Log.w(TAG,"Recognition watchdog: no final result after end of speech");
            // Silent recovery after an incomplete result.
            try{recognizer.cancel();recognizer.destroy();}catch(Exception ignored){}
            recognizer=null;
            handler.postDelayed(this::startRecognition,900);
        }
    };
    // Some vendor recognizers occasionally never call onReadyForSpeech().
    // A separate startup watchdog prevents the always-on service from staying silent forever.
    private int recognitionStartupFailures=0;
    private final Runnable recognitionStartupWatchdog=()->{
        if(running&&!speaking&&recognizer!=null&&!phraseHandled){
            recognitionStartupFailures++;
            Log.w(TAG,"Recognition startup watchdog: recognizer did not become ready; attempt "+recognitionStartupFailures);
            try{recognizer.cancel();recognizer.destroy();}catch(Exception ignored){}
            recognizer=null;
            if(recognitionStartupFailures>=3){
                notifyStatus("Фоновая служба запущена, но Android не подготовил распознавание речи. Проверьте системную службу распознавания и доступ к микрофону.");
                handler.postDelayed(()->{if(running&&!speaking){recognitionStartupFailures=0;startRecognition();}},5000);
            }else{
                notifyStatus("Android не ответил на запуск распознавания. Повторяю попытку…");
                handler.postDelayed(this::startRecognition,1500);
            }
        }
    };
    @Override public void onCreate(){
        super.onCreate();
        // Promote the microphone service before initializing external Android TTS providers.
        createChannel();
        screenReceiver=new BroadcastReceiver(){
            @Override public void onReceive(Context context,Intent intent){
                String action=intent==null?"":intent.getAction();
                Log.i(TAG,"Device screen event: "+action+"; service running="+running+"; recognizer ready="+recognitionReady);
                if(Intent.ACTION_SCREEN_ON.equals(action)||Intent.ACTION_USER_PRESENT.equals(action)){
                    if(running&&!speaking&&!recognitionReady){
                        handler.postDelayed(()->{
                            if(running&&!speaking){
                                try{if(recognizer!=null){recognizer.cancel();recognizer.destroy();}}catch(Exception ignored){}
                                recognizer=null;
                                startRecognition();
                            }
                        },900);
                    }
                }
            }
        };
        IntentFilter filter=new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(screenReceiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenReceiver,filter);
    }
    private void initializeTtsAfterForeground(){
        if(ttsInitializationStarted)return;
        ttsInitializationStarted=true;
        try{
            Intent ttsIntent=new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            List<android.content.pm.ResolveInfo> services=getPackageManager().queryIntentServices(ttsIntent,0);
            for(android.content.pm.ResolveInfo service:services){
                if(service.serviceInfo!=null&&service.serviceInfo.packageName!=null&&!ttsEngineNames.contains(service.serviceInfo.packageName))
                    ttsEngineNames.add(service.serviceInfo.packageName);
            }
        }catch(Exception e){Log.w(TAG,"Cannot enumerate TTS services",e);}
        // Last resort: let Android choose its configured default TTS engine.
        ttsEngineNames.add(null);
        initTtsEngine();
        handler.postDelayed(ttsInitTimeout,12000);
    }
    private void initTtsEngine(){
        if(ttsEngineIndex>=ttsEngineNames.size()){
            ttsReady=false;
            notifyStatus("Не найден рабочий голосовой движок. Откройте настройки Android → Преобразование текста в речь и установите любой русский голос.");
            return;
        }
        final String engineName=ttsEngineNames.get(ttsEngineIndex++);
        final int generation=++ttsInitGeneration;
        try{
            String engineLabel=engineName==null?"системный голос Android по умолчанию":engineName;
            notifyStatus("Подключаю голосовой ответ…");
            tts=new TextToSpeech(this,status->handler.post(()->{
                if(generation!=ttsInitGeneration)return;
                if(status!=TextToSpeech.SUCCESS){shutdownTts();initTtsEngine();return;}
                int languageStatus=tts.setLanguage(new Locale("ru","RU"));
                if(languageStatus==TextToSpeech.LANG_MISSING_DATA||languageStatus==TextToSpeech.LANG_NOT_SUPPORTED){
                    shutdownTts();initTtsEngine();return;
                }
                tts.setSpeechRate(1.12f);
                if(Build.VERSION.SDK_INT>=21)tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener(){
                    @Override public void onStart(String id){}
                    @Override public void onDone(String id){handler.post(()->{handler.removeCallbacks(ttsSpeakWatchdog);speaking=false;if(stopAfterSpeech){stopSelf();return;}notifyStatus(awaitingCommand?"Слушаю следующую фразу.":"Ответ завершён. Слушаю дальше.");restart();});}
                    @Override public void onError(String id){handler.post(()->{handler.removeCallbacks(ttsSpeakWatchdog);speaking=false;if(stopAfterSpeech){stopSelf();return;}notifyStatus("Не удалось запустить озвучивание. Переключаю голосовой движок…");switchToNextTtsEngine();});}
                });
                ttsReady=true;
                handler.removeCallbacks(ttsInitTimeout);
                notifyStatus("Голос готов. Слушаю команду «Джарвис».");
                if(pendingSpeech!=null){String queued=pendingSpeech;pendingSpeech=null;speakNow(queued);}
            }),engineName);
            handler.removeCallbacks(ttsInitTimeout);
            handler.postDelayed(ttsInitTimeout,12000);
        }catch(Exception e){Log.e(TAG,"TTS engine init failed: "+engineName,e);shutdownTts();initTtsEngine();}
    }
    private void tryNextTtsEngine(){
        if(ttsReady)return;
        handler.removeCallbacks(ttsInitTimeout);
        shutdownTts();
        initTtsEngine();
    }
    private void switchToNextTtsEngine(){
        handler.removeCallbacks(ttsInitTimeout);
        shutdownTts();
        initTtsEngine();
    }
    private void shutdownTts(){
        ttsReady=false;
        if(tts!=null){try{tts.stop();tts.shutdown();}catch(Exception ignored){}tts=null;}
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null && "STOP".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        try{
            Notification n=buildNotification();
            if(Build.VERSION.SDK_INT>=29) startForeground(NOTIFICATION_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(NOTIFICATION_ID,n);
        }catch(Exception e){
            Log.e(TAG,"Cannot promote microphone service to foreground",e);
            publishVoiceStatus(false,"Не удалось включить голосовую службу: "+e.getClass().getSimpleName());
            stopSelf();
            return START_NOT_STICKY;
        }
        if(!running){
            running=true;
            getSharedPreferences("jarvis_voice_state",MODE_PRIVATE).edit().putBoolean("running",true).apply();
            try{
                PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
                wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Jarvis:VoiceWakeLock");
                wakeLock.setReferenceCounted(false);
                // Keep the CPU awake for the lifetime of the foreground voice service,
                // including while the display is off. Released in onDestroy().
                wakeLock.acquire();
            }catch(Exception e){Log.w(TAG,"WakeLock unavailable",e);}
            publishVoiceStatus(true,"Служба запущена. Подготавливаю голосовой ответ…");
            initializeTtsAfterForeground();
            startRecognition();
        }
        return START_STICKY;
    }
    private void createChannel(){
        if(Build.VERSION.SDK_INT>=26){NotificationChannel ch=new NotificationChannel(CHANNEL,"J.A.R.V.I.S. — голосовой режим",NotificationManager.IMPORTANCE_LOW);ch.setDescription("Постоянное голосовое прослушивание по вашей команде");ch.setSound(null,null);ch.enableVibration(false);ch.enableLights(false);getSystemService(NotificationManager.class).createNotificationChannel(ch);}
    }
    private Notification buildNotification(){return buildNotification("Скажите «Джарвис» и затем команду.");}
    private Notification buildNotification(String status){
        Intent stop=new Intent(this,AlwaysOnVoiceService.class).setAction("STOP");
        PendingIntent pi=PendingIntent.getService(this,7413,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        Intent installVoice=new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
        PendingIntent voicePi=PendingIntent.getActivity(this,7414,installVoice,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("J.A.R.V.I.S. — голосовой режим").setContentText(status).setOngoing(true).addAction(android.R.drawable.ic_menu_manage,"Установить голос",voicePi).addAction(android.R.drawable.ic_media_pause,"Остановить",pi).build();
    }
    private void publishVoiceStatus(boolean active,String status){
        try{
            Intent event=new Intent("ai.jarvis.mobile.VOICE_STATUS");
            event.setPackage(getPackageName());
            event.putExtra("active",active);
            event.putExtra("status",status);
            sendBroadcast(event);
        }catch(Exception e){Log.w(TAG,"Cannot publish voice status",e);}
    }
    private void notifyStatus(String status){
        try{((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION_ID,buildNotification(status));}catch(Exception ignored){}
        publishVoiceStatus(running,status);
    }
    private void startRecognition(){
        if(!running||speaking)return;
        handler.removeCallbacks(recognitionWatchdog);
        handler.removeCallbacks(recognitionResultWatchdog);
        handler.removeCallbacks(recognitionStartupWatchdog);
        lastPartialTranscript="";
        phraseHandled=false;
        try{
            if(recognizer!=null){recognizer.destroy();recognizer=null;}
            if(!SpeechRecognizer.isRecognitionAvailable(this)){
                Log.e(TAG,"Speech recognition unavailable");
                notifyStatus("Фоновая служба работает, но в Android не найдена служба распознавания речи. Установите или включите системное приложение распознавания.");
                handler.postDelayed(this::startRecognition,5000);
                return;
            }
            boolean offlineMode=getSharedPreferences("jarvis_settings",MODE_PRIVATE).getBoolean("offline_mode",false);
            if(Build.VERSION.SDK_INT>=31&&offlineMode&&SpeechRecognizer.isOnDeviceRecognitionAvailable(this)){
                recognizer=SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                Log.i(TAG,"Using on-device speech recognizer in offline mode");
            }else{
                recognizer=SpeechRecognizer.createSpeechRecognizer(this);
                if(offlineMode)Log.w(TAG,"On-device recognizer unavailable; using system recognizer with offline preference");
            }
            recognizer.setRecognitionListener(new RecognitionListener(){
                public void onReadyForSpeech(Bundle p){
                    recognitionReady=true;
                    handler.removeCallbacks(recognitionStartupWatchdog);
                    recognitionStartupFailures=0;
                    handler.removeCallbacks(recognitionWatchdog);
                    handler.postDelayed(recognitionWatchdog,60000);
                    notifyStatus("Фоновое прослушивание активно. Скажите «Джарвис».");
                }
                public void onBeginningOfSpeech(){
                    handler.removeCallbacks(recognitionStartupWatchdog);
                    handler.removeCallbacks(recognitionWatchdog);
                    handler.postDelayed(recognitionWatchdog,60000);
                    // No transient listening status.
                }
                public void onRmsChanged(float r){}
                public void onBufferReceived(byte[] b){}
                public void onEndOfSpeech(){
                    recognitionReady=false;
                    handler.removeCallbacks(recognitionStartupWatchdog);
                    handler.removeCallbacks(recognitionWatchdog);
                    handler.removeCallbacks(recognitionResultWatchdog);
                    handler.postDelayed(recognitionResultWatchdog,4500);
                    // Wait without flashing status messages.
                }
                public void onError(int e){
                    recognitionReady=false;
                    handler.removeCallbacks(recognitionStartupWatchdog);
                    handler.removeCallbacks(recognitionWatchdog);
                    handler.removeCallbacks(recognitionResultWatchdog);
                    Log.w(TAG,"SpeechRecognizer error="+e);
                    if(e==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS){
                        notifyStatus("Нет доступа к микрофону. Разрешите микрофон для J.A.R.V.I.S.");
                    }
                    if(!phraseHandled&&!lastPartialTranscript.trim().isEmpty()){
                        String partial=lastPartialTranscript.trim();
                        // A partial result may be cut off. Before activation, only accept it
                        // when it clearly contains the wake word; otherwise keep waiting.
                        if(awaitingCommand||hasWakeWord(partial)){
                            phraseHandled=true;
                            Log.i(TAG,"Using partial recognition after error "+e+": "+partial);
                            notifyStatus("Распознал фразу: "+partial+". Отправляю запрос…");
                            handlePhrase(partial);
                            return;
                        }
                    }
                    long retryDelay;
                    if(e==SpeechRecognizer.ERROR_CLIENT){
                        retryDelay=500;
                    }else if(e==SpeechRecognizer.ERROR_NO_MATCH||e==SpeechRecognizer.ERROR_SPEECH_TIMEOUT){
                        retryDelay=180;
                    }else if(e==SpeechRecognizer.ERROR_RECOGNIZER_BUSY){
                        retryDelay=500;
                    }else if(e==SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS){
                        retryDelay=5000;
                    }else{
                        retryDelay=700;
                    }
                    if(running&&!speaking){
                        handler.postDelayed(()->{
                            if(!running||speaking)return;
                            try{if(recognizer!=null){recognizer.cancel();recognizer.destroy();}}catch(Exception ignored){}
                            recognizer=null;
                            startRecognition();
                        },retryDelay);
                    }
                }
                public void onResults(Bundle b){
                    handler.removeCallbacks(recognitionStartupWatchdog);
                    handler.removeCallbacks(recognitionWatchdog);
                    handler.removeCallbacks(recognitionResultWatchdog);
                    if(phraseHandled)return;
                    ArrayList<String> a=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String chosen=selectBestTranscript(a,b.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES));
                    // A final result is normally more reliable than a partial hypothesis.
                    // Keep the partial only when it is the sole candidate with the wake word.
                    if(lastPartialTranscript!=null&&!lastPartialTranscript.trim().isEmpty()
                        &&!awaitingCommand&&hasWakeWord(lastPartialTranscript)
                        &&(chosen==null||!hasWakeWord(chosen)))chosen=lastPartialTranscript.trim();
                    if(chosen!=null&&!chosen.trim().isEmpty()){
                        phraseHandled=true;
                        Log.i(TAG,"Recognized: "+chosen);
                        notifyStatus("Распознано: "+chosen+". Отправляю запрос…");
                        handlePhrase(chosen);
                    }else{
                        // Ignore unrecognized audio silently.
                        restart();
                    }
                }
                public void onPartialResults(Bundle b){
                    ArrayList<String> a=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if(a!=null&&!a.isEmpty()){
                        String partialChoice=selectBestTranscript(a,null);
                        if(partialChoice!=null&&!partialChoice.trim().isEmpty())lastPartialTranscript=partialChoice;
                        Log.d(TAG,"Partial recognition: "+lastPartialTranscript);
                    }
                }
                public void onEvent(int t,Bundle p){}
            });
            Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,getSharedPreferences("jarvis_settings",MODE_PRIVATE).getBoolean("offline_mode",false));
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,8);
            ArrayList<String> speechHints=new ArrayList<>(Arrays.asList(
                "Джарвис","Джарвес","Джервис","Жарвис","Jarvis","Джарвиз",
                "пожалуйста","объясни","расскажи","найди","поищи","открой","закрой",
                "позвони","набери","включи","выключи","остановись","отмена",
                "сколько","почему","зачем","как работает","помоги","повтори",
                "переведи","посчитай","реши задачу","напомни","который час","ТикТок","TikTok","тик ток","открой ТикТок","открой приложение",
                "следующий вопрос","найди человека","найти человека","найди по номеру","проверь номер","проверить номер","номер телефона","да","нет","первый","второй","третий"));
            i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,speechHints);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,3500);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,2400);
            // Keep the persistent foreground notification neutral.
            // Briefly mute the Android system click some Tecno builds play at every recognizer restart.
            AudioManager audio=(AudioManager)getSystemService(AUDIO_SERVICE);
            int systemVolume=audio.getStreamVolume(AudioManager.STREAM_SYSTEM);
            if(systemVolume>0)audio.setStreamVolume(AudioManager.STREAM_SYSTEM,0,0);
            recognizer.startListening(i);
            handler.removeCallbacks(recognitionStartupWatchdog);
            handler.postDelayed(recognitionStartupWatchdog,15000);
            if(systemVolume>0)handler.postDelayed(()->{
                try{audio.setStreamVolume(AudioManager.STREAM_SYSTEM,systemVolume,0);}catch(Exception ignored){}
            },900);
        }catch(Exception e){Log.e(TAG,"recognition start failed",e);handler.postDelayed(this::startRecognition,900);}
    }
    private String selectBestTranscript(ArrayList<String> candidates,float[] confidence){
        if(candidates==null||candidates.isEmpty())return lastPartialTranscript;
        int bestIndex=-1;
        double bestScore=-Double.MAX_VALUE;
        for(int n=0;n<candidates.size();n++){
            String candidate=candidates.get(n);
            if(candidate==null||candidate.trim().isEmpty())continue;
            String clean=candidate.trim();
            double score=Math.min(clean.length(),120)*0.012
                +Math.min(clean.split("\\s+").length,20)*0.035;
            if(confidence!=null&&confidence.length==candidates.size()&&confidence[n]>=0)
                score+=confidence[n]*1.8;
            if(!awaitingCommand&&hasWakeWord(clean))score+=4.0;
            if(awaitingCommand&&hasWakeWord(clean))score+=0.15;
            if(score>bestScore){bestScore=score;bestIndex=n;}
        }
        return bestIndex>=0?candidates.get(bestIndex).trim():lastPartialTranscript;
    }
    private void handlePhrase(String phrase){
        String command=phrase==null?"":phrase.trim();
        if(command.isEmpty()){restart();return;}
        String low=command.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        if(!pendingCallMatches.isEmpty()){
            String choice=low.replaceAll("[^\\p{L}\\p{N} ]","").trim();
            int number=(choice.contains("втор")||choice.equals("2"))?1:(choice.contains("трет")||choice.equals("3"))?2:(choice.contains("перв")||choice.equals("1"))?0:-1;
            if(number>=0&&number<pendingCallMatches.size()){PhoneMatch selected=pendingCallMatches.get(number);pendingCallMatches.clear();placeCall(selected);return;}
            if(choice.contains("отмена")||choice.contains("не надо")){pendingCallMatches.clear();say("Звонок отменён, сэр.");return;}
        }
        // App launching and explicit contact-call commands are handled locally even
        // when the wake word was missed or the conversation window expired.
        // An explicit "позвони ..." is itself the user's action request.
        if(handleAppOpenCommand(command))return;
        if(handleCallCommand(command))return;
        // Native Android app-launch and contact-call commands are handled before server chat.
        // Wake-word session: say "Джарвис" once, then speak naturally.
        // Keep the conversation open for 30 seconds after each utterance.
        int wakeEnd=findWakeWordEnd(low);
        if(!awaitingCommand){
            if(wakeEnd<0){restart();return;}
            awaitingCommand=true;
            refreshConversationTimeout();
            command=command.substring(Math.min(wakeEnd,command.length())).replaceFirst("^[,.:;\\s]+","");
            if(command.trim().isEmpty()){
                say("Да, сэр.");
                return;
            }
        }else{
            refreshConversationTimeout();
            if(wakeEnd>=0){
                command=command.substring(Math.min(wakeEnd,command.length())).replaceFirst("^[,.:;\\s]+","");
                if(command.trim().isEmpty()){
                    say("Да, сэр.");
                    return;
                }
            }
        }
        String control=command.toLowerCase(new Locale("ru","RU")).replace("ё","е")
            .replaceAll("[^\\p{L}\\p{N} ]"," ").replaceAll("\\s+"," ").trim();
        if(control.matches("^(выключись|выключи|отключись|остановись|замолчи)$")){
            awaitingCommand=false;
            handler.removeCallbacks(conversationTimeout);
            stopAfterSpeech=true;
            say("Хорошо, сэр. Автономная голосовая служба выключается. Для повторного запуска используйте кнопку в приложении.");
            return;
        }
        if(control.matches("^(включи|активируй) (автономный|офлайн) режим$")){
            getSharedPreferences("jarvis_settings",MODE_PRIVATE).edit().putBoolean("offline_mode",true).apply();
            say("Автономный режим включён, сэр.");
            return;
        }
        if(control.matches("^(выключи|отключи) (автономный|офлайн) режим$")){
            getSharedPreferences("jarvis_settings",MODE_PRIVATE).edit().putBoolean("offline_mode",false).apply();
            say("Автономный режим выключен, сэр.");
            return;
        }
        if(handleAlarmCommand(command))return;
        if(handlePhoneCheckCommand(command))return;
        final String text=command.trim();
        if(text.isEmpty()){restart();return;}
        notifyStatus("Распознано: "+text+". Отправляю запрос…");
        new Thread(()->askServer(text)).start();
    }
    private boolean handleAlarmCommand(String command){
        String q=command==null?"":command.toLowerCase(new Locale("ru","RU")).replace("ё","е").trim();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile(
            "^(?:пожалуйста\\s+)?(?:поставь|установи|создай|заведи)\\s+(?:мне\\s+)?будильник\\s+(?:на|в)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(?:час(?:ов|а)?\\s*)?(утра|дня|вечера|ночи)?[.! ]*$"
        ).matcher(q);
        if(!m.matches())return false;
        int hour=Integer.parseInt(m.group(1));
        int minute=m.group(2)==null?0:Integer.parseInt(m.group(2));
        String period=m.group(3)==null?"":m.group(3);
        if(hour>23||minute>59||(!period.isEmpty()&&(hour==0||hour>12))){
            say("Не понял время будильника. Назовите, например, восемь утра или семь тридцать вечера.");
            return true;
        }
        if(("дня".equals(period)||"вечера".equals(period))&&hour<12)hour+=12;
        if(("утра".equals(period)||"ночи".equals(period))&&hour==12)hour=0;
        final int alarmHour=hour,alarmMinute=minute;
        Intent alarm=new Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
        alarm.putExtra(android.provider.AlarmClock.EXTRA_HOUR,alarmHour);
        alarm.putExtra(android.provider.AlarmClock.EXTRA_MINUTES,alarmMinute);
        alarm.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI,true);
        alarm.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE,"J.A.R.V.I.S.");
        alarm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{
            android.app.KeyguardManager keyguard=(android.app.KeyguardManager)getSystemService(KEYGUARD_SERVICE);
            boolean locked=keyguard!=null&&keyguard.isKeyguardLocked();
            if(!locked){
                startActivity(alarm);
                say("Передал команду приложению Часы на "+String.format(Locale.ROOT,"%02d:%02d",alarmHour,alarmMinute)+". Проверьте, что будильник появился.");
            }else{
                PendingIntent openClock=PendingIntent.getActivity(this,7420,alarm,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                Notification.Builder notice=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
                notice.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("J.A.R.V.I.S. — будильник")
                    .setContentText("Нажмите, чтобы передать установку будильника на "+String.format(Locale.ROOT,"%02d:%02d",alarmHour,alarmMinute)+" приложению Часы.")
                    .setAutoCancel(true).setContentIntent(openClock)
                    .addAction(android.R.drawable.ic_lock_idle_alarm,"Открыть Часы",openClock);
                ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(7420,notice.build());
                say("Телефон заблокирован, поэтому Android не разрешил мне открыть Часы поверх экрана блокировки. Я отправил уведомление. Нажмите его, чтобы подтвердить установку будильника.");
            }
        }catch(Exception e){
            Log.e(TAG,"Cannot hand alarm request to Clock app",e);
            say("Не удалось передать будильник приложению Часы. Проверьте, что на телефоне установлено приложение Часы.");
        }
        return true;
    }
    private void refreshConversationTimeout(){handler.removeCallbacks(conversationTimeout);handler.postDelayed(conversationTimeout,30000);}
    private boolean hasWakeWord(String phrase){return findWakeWordEnd(phrase==null?"":phrase.toLowerCase(new Locale("ru","RU")).replace("ё","е"))>=0;}
    private int findWakeWordEnd(String phrase){
        String[] wakeWords={"джарвис","джарвес","джервис","жарвис","жарвес","джарвиз","джарвус","jarvis"};
        int offset=0;
        for(String token:phrase.split("\\s+")){
            String clean=token.replaceAll("^[^\\p{L}]+|[^\\p{L}]+$","");
            if(clean.isEmpty()){offset+=token.length()+1;continue;}
            for(String wake:wakeWords){
                if(clean.equals(wake)||editDistanceAtMostOne(clean,wake)<=1){
                    return offset+token.length();
                }
            }
            offset+=token.length()+1;
        }
        return -1;
    }
    private int editDistanceAtMostOne(String a,String b){
        if(Math.abs(a.length()-b.length())>1)return 2;
        int i=0,j=0,errors=0;
        while(i<a.length()&&j<b.length()){
            if(a.charAt(i)==b.charAt(j)){i++;j++;continue;}
            if(++errors>1)return errors;
            if(a.length()>b.length())i++;
            else if(b.length()>a.length())j++;
            else {i++;j++;}
        }
        if(i<a.length()||j<b.length())errors++;
        return errors;
    }
    private boolean handleAppOpenCommand(String command){
        String q=command==null?"":command.toLowerCase(new Locale("ru","RU")).replace("ё","е").trim();
        q=q.replaceFirst("^(?:джарвис|джарвес|джервис|жарвис|jarvis)[, ]+","");
        boolean hasVerb=q.matches("^(открой|запусти|включи|открыть|запустить)\\s+.*");
        String target=hasVerb?q.replaceFirst("^(открой|запусти|включи|открыть|запустить)\\s+",""):q;
        target=target.replaceFirst("^мне\\s+","").replaceFirst("^(?:приложение|апп)\\s+","").replaceFirst("^мне\\s+","")
            .replaceAll("[.!?,]+$","").replaceAll("\\s+"," ").trim();
        String normalized=target.replaceAll("[^\\p{L}\\p{N}]","");
        // TikTok launching is intentionally disabled; let ordinary conversation handling process this phrase.
        if(normalized.matches("(тикток|tiktok|tiktokmod|тик-ток|тиктокк)"))return false;
        if(!hasVerb)return false;
        String packageName=null,label=null;
        if(normalized.matches("ютуб|youtube")){packageName="com.google.android.youtube";label="YouTube";}
        else if(normalized.matches("телеграм|telegram")){packageName="org.telegram.messenger";label="Telegram";}
        else if(normalized.matches("ватсап|whatsapp|вотсап")){packageName="com.whatsapp";label="WhatsApp";}
        else if(normalized.matches("инстаграм|instagram")){packageName="com.instagram.android";label="Instagram";}
        if(packageName==null)return false;
        try{
            android.content.pm.PackageManager pm=getPackageManager();
            Intent launch=pm.getLaunchIntentForPackage(packageName);
            if(launch==null){
                say("Не нашёл установленное приложение «"+label+"», сэр.");
                return true;
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
            say("Открываю "+label+", сэр.");
        }catch(Exception e){
            Log.e(TAG,"Cannot open app "+packageName,e);
            say("Не получилось открыть "+label+", сэр.");
        }
        return true;
    }

    private static class PhoneMatch {
        final String name,number;
        PhoneMatch(String name,String number){this.name=name;this.number=number;}
    }
    private boolean handlePhoneCheckCommand(String command){
        String lower=command==null?"":command.toLowerCase(new Locale("ru","RU")).replace("ё","е").trim();
        boolean findPerson=lower.matches("^(найди|найти|поищи|поиск)\\s+(человека|человека по номеру|по номеру)(.*)$")
                || lower.matches("^(найди|найти|поищи)\\s+по\\s+номеру(.*)$");
        boolean phoneCheck=lower.matches("^(проверь|проверить|пробей|пробить|узнай|узнать)\\s+(этот\\s+)?(номер|телефон)(.*)$")
                || lower.matches("^(что за|информация о)\\s+(номер|телефон)(.*)$");
        boolean followupNumber=awaitingSherlockNumber&&lower.matches("^\\+?[\\d\\s().-]{7,20}$");
        if(!findPerson&&!phoneCheck&&!followupNumber)return false;
        String digits=command.replaceAll("\\D","");
        if(digits.length()<7){if(findPerson){awaitingSherlockNumber=true;say("Назовите номер телефона, сэр.");}else say("Назовите номер телефона полностью, сэр.");return true;}
        if(digits.length()>15){say("В номере слишком много цифр. Проверьте его и повторите.");return true;}
        awaitingSherlockNumber=false;
        try{
            String deepLink="https://t.me/cyberf6623wbot?text="+java.net.URLEncoder.encode(digits,"UTF-8");
            Intent openBot=new Intent(Intent.ACTION_VIEW,Uri.parse(deepLink));
            openBot.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(openBot);
            say("Открываю Sherlock в Telegram. Номер вставлен в поле сообщения. Проверьте его и нажмите отправить.");
        }catch(Exception e){
            Log.e(TAG,"Cannot open Sherlock Telegram bot",e);
            say("Не удалось открыть Telegram. Установите Telegram и повторите команду.");
        }
        return true;
    }

    private String normalizeSpokenContact(String value){
        String v=value==null?"":value.toLowerCase(new Locale("ru","RU")).replace("ё","е")
            .replaceAll("[^\\p{L}\\p{N}]","").trim();
        v=v.replaceFirst("^(моей|моему|мою|моего|моим|мой|моя|моих|пожалуйста)+","");
        // Convert common spoken dative forms to the contact's nominative form.
        // Examples: «позвони Вове» -> «Вова», «Диме» -> «Дима».
        Map<String,String> spokenForms=new HashMap<>();
        spokenForms.put("вове","вова"); spokenForms.put("диме","дима");
        spokenForms.put("саше","саша"); spokenForms.put("паше","паша");
        spokenForms.put("мише","миша"); spokenForms.put("геше","геша");
        spokenForms.put("леше","леша"); spokenForms.put("леше","леша");
        spokenForms.put("андрею","андрей"); spokenForms.put("сергею","сергей");
        spokenForms.put("алексею","алексей"); spokenForms.put("евгению","евгений");
        spokenForms.put("валерию","валерий"); spokenForms.put("василию","василий");
        spokenForms.put("лаврентию","лаврентий");
        if(spokenForms.containsKey(v))v=spokenForms.get(v);
        // Recognize only known family-name forms. Do not collapse every name
        // beginning with "мам"/"пап" into the same contact.
        if(v.matches("мам(а|е|у|ой|ы|уля|улечка|очка|очк[аиу]|усик)"))return "мама";
        if(v.matches("пап(а|е|у|ой|ы|уля|очка|очк[аиу]|ик)"))return "папа";
        if(v.matches("бабушк(а|е|у|ой|и)|бабул(я|е|ю|ей|и)"))return "бабушка";
        if(v.matches("дедушк(а|е|у|ой|и)|дедул(я|е|ю|ей|и)"))return "дедушка";
        if(v.matches("сестр(а|е|у|ой|ы)"))return "сестра";
        if(v.matches("брат(а|у|ом|е)?"))return "брат";
        return v;
    }
    private boolean handleCallCommand(String command){
        String lower=command.toLowerCase(new Locale("ru","RU")).replace("ё","е")
            .replaceAll("[.!?,]+$","").trim();
        if(!lower.matches("^(?:(?:пожалуйста)\\s+)?(?:(?:можешь|можно|надо|давай)\\s+)?(?:позвони|позвонить|набери|набрать|вызови)\\s+.+$"))return false;
        String target=lower.replaceFirst("^(?:(?:пожалуйста)\\s+)?(?:(?:можешь|можно|надо|давай)\\s+)?(?:позвони|позвонить|набери|набрать|вызови)\\s+","")
            .replaceFirst("^(?:моей|моему|мою|моего|моим|мой|моя)\\s+","")
            .replaceFirst("^(?:контакту|контакт)\\s+","")
            .replaceAll("\\s+(?:пожалуйста|сейчас|быстро)$","").trim();
        if(target.isEmpty()){say("Кому позвонить, сэр?");return true;}
        // Reading the address book and placing a call are separate permissions.
        // Do not block contact lookup just because CALL_PHONE has not been granted yet.
        if(checkSelfPermission(Manifest.permission.READ_CONTACTS)!=PackageManager.PERMISSION_GRANTED){
            Log.w(TAG,"READ_CONTACTS is not granted in voice service");
            say("У JARVIS нет разрешения на чтение контактов. Разрешите Контакты в настройках приложения.");return true;
        }
        String wanted=normalizeSpokenContact(target);
        ArrayList<PhoneMatch> matches=new ArrayList<>();
        android.database.Cursor cursor=null;
        try{
            cursor=getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,ContactsContract.CommonDataKinds.Phone.NUMBER},
                null,null,ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME+" COLLATE LOCALIZED ASC");
            if(cursor==null){
                Log.e(TAG,"Contacts provider returned a null cursor");
                say("Не удалось открыть телефонную книгу. Проверьте разрешение Контакты и попробуйте ещё раз.");return true;
            }
            while(cursor.moveToNext()){
                String name=cursor.getString(0),number=cursor.getString(1);
                if(name==null||number==null||number.trim().isEmpty())continue;
                String candidate=normalizeSpokenContact(name);
                boolean familyTarget= wanted.equals("мама")||wanted.equals("папа")||wanted.equals("бабушка")||wanted.equals("дедушка")||wanted.equals("сестра")||wanted.equals("брат");
                // For family labels require a canonical exact match; partial-name
                // matching can otherwise offer unrelated contacts.
                boolean match=familyTarget?candidate.equals(wanted):
                    (candidate.equals(wanted)||candidate.startsWith(wanted)||wanted.startsWith(candidate)||candidate.contains(wanted));
                if(!match)continue;
                boolean duplicate=false;
                for(PhoneMatch m:matches)if(m.number.replaceAll("\\D","").equals(number.replaceAll("\\D",""))){duplicate=true;break;}
                if(!duplicate)matches.add(new PhoneMatch(name,number));
            }
        }catch(SecurityException e){
            Log.e(TAG,"READ_CONTACTS was denied while querying contacts",e);
            say("Android заблокировал чтение контактов. Проверьте разрешение Контакты для JARVIS.");return true;
        }catch(Exception e){
            Log.e(TAG,"contacts lookup failed",e);
            say("Не удалось прочитать телефонную книгу. Попробуйте ещё раз.");return true;
        }
        finally{if(cursor!=null)cursor.close();}
        if(matches.isEmpty()){say("Не нашёл контакт «"+target+"» с номером телефона. Проверьте, как он записан в телефонной книге, сэр.");return true;}
        if(matches.size()>1){
            pendingCallMatches.clear();pendingCallMatches.addAll(matches.subList(0,Math.min(3,matches.size())));
            StringBuilder prompt=new StringBuilder("Нашёл несколько контактов. ");
            for(int i=0;i<pendingCallMatches.size();i++)prompt.append(i+1).append(": ").append(pendingCallMatches.get(i).name).append(". ");
            prompt.append("Скажите первый, второй или третий. Для отмены скажите «отмена».");
            say(prompt.toString());return true;
        }
        placeCall(matches.get(0));return true;
    }
    private void placeCall(PhoneMatch match){
        try{
            boolean directCallAllowed=checkSelfPermission(Manifest.permission.CALL_PHONE)==PackageManager.PERMISSION_GRANTED;
            notifyStatus((directCallAllowed?"Звоню: ":"Открываю набор номера: ")+match.name);
            say(directCallAllowed?"Звоню "+match.name+", сэр.":"Открываю номер "+match.name+" в звонилке. Нажмите кнопку вызова, сэр.");
            handler.postDelayed(()->{
                try{
                    Uri phoneUri=Uri.fromParts("tel",match.number,null);
                    Intent call=new Intent(directCallAllowed?Intent.ACTION_CALL:Intent.ACTION_DIAL,phoneUri);
                    call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(call);
                }catch(SecurityException denied){
                    Log.w(TAG,"Direct call permission denied; falling back to dialer",denied);
                    try{
                        Intent dial=new Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",match.number,null));
                        dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(dial);
                        notifyStatus("Номер открыт в звонилке: "+match.name);
                    }catch(Exception fallbackError){
                        Log.e(TAG,"Cannot open dialer fallback",fallbackError);
                        say("Не удалось открыть приложение телефона, сэр.");
                    }
                }catch(Exception e){
                    Log.e(TAG,"call launch failed",e);
                    try{
                        Intent dial=new Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",match.number,null));
                        dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(dial);
                        notifyStatus("Номер открыт в звонилке: "+match.name);
                    }catch(Exception fallbackError){
                        Log.e(TAG,"dialer fallback failed",fallbackError);
                        say("Не удалось открыть приложение телефона, сэр.");
                    }
                }
            },900);
        }catch(Exception e){Log.e(TAG,"call failed",e);say("Не удалось выполнить звонок.");}
    }
    private String offlineVoiceAnswer(String question){
        String q=question==null?"":question.toLowerCase(new Locale("ru","RU")).replace("ё","е").trim();
        if(isTimeRequest(q)){
            String city=q.replaceAll("^(джарвис[, ]*)?","").replaceAll("сколько\\s+(сейчас\\s+)?врем(?:я|ени)"," ").replaceAll("котор(ый|ое)\\s+(сейчас\\s+)?час"," ").replaceAll("(?:точн\\p{L}*\\s+)?текущ\\p{L}*\\s+врем\\p{L}*|сейчас\\s+время|время"," ").replaceAll("\\b(в|во|городе|город|сейчас|щас|там|скажи|пожалуйста)\\b"," ").replaceAll("[?!.:,;]"," ").replaceAll("\\s+"," ").trim();
            Map<String,String> zones=new HashMap<>();
            zones.put("орле","Europe/Moscow");zones.put("орёл","Europe/Moscow");zones.put("орел","Europe/Moscow");zones.put("москве","Europe/Moscow");zones.put("париже","Europe/Paris");zones.put("амстердаме","Europe/Amsterdam");zones.put("лондоне","Europe/London");zones.put("берлине","Europe/Berlin");zones.put("риме","Europe/Rome");zones.put("мадриде","Europe/Madrid");zones.put("стамбуле","Europe/Istanbul");zones.put("нью йорке","America/New_York");zones.put("токио","Asia/Tokyo");zones.put("дубае","Asia/Dubai");
            String zone=city.isEmpty()?TimeZone.getDefault().getID():zones.get(city);
            if(zone==null)return "Сэр, этого города пока нет в моём автономном справочнике часовых поясов. При подключении к интернету я определю его автоматически.";
            java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("HH:mm, EEEE, d MMMM",new Locale("ru","RU"));
            fmt.setTimeZone(TimeZone.getTimeZone(zone));
            return (city.isEmpty()?"По местному времени телефона сейчас ":"В городе "+city+" сейчас ")+fmt.format(new Date())+".";
        }
        if(q.matches(".*(как дела|как ты|как поживаешь).*"))return "Всё хорошо, сэр. Я работаю в автономном режиме и готов помочь. А у вас как дела?";
        if(q.matches(".*(привет|здравствуй|добрый день|доброе утро|добрый вечер).*"))return "Здравствуйте, сэр. Я на связи. Чем могу помочь?";
        if(q.matches(".*(что ты умеешь|что умеешь|помоги).*"))return "Могу поддержать простой разговор и помочь с типовыми математическими задачами из локальных материалов. Назовите предмет: алгебра, геометрия, вероятность или статистика.";
        if(q.matches(".*(алгебр|геометр|вероятност|статистик|математик).*"))return "Понял, сэр. Назовите класс, учебник, страницу и номер задания. Если точного текста нет в локальных материалах, продиктуйте условие, и я помогу разобрать его.";
        if(q.matches(".*(задач|упражнен|параграф|номер).*"))return "Конечно, сэр. По какому предмету задача: алгебра, геометрия, вероятность или статистика? Затем назовите класс, страницу и номер. Если условие не найдено локально, продиктуйте его.";
        if(q.matches(".*(спасибо|благодарю).*"))return "Всегда пожалуйста, сэр. Я остаюсь в автономном режиме и продолжаю ждать команду.";
        if(q.matches(".*(пока|до свидания).*"))return "До встречи, сэр. Я остаюсь в режиме ожидания ключевого слова «Джарвис».";
        return "Я услышал вас, сэр. Сейчас включён автономный режим: могу поддержать простой диалог и помочь с типовыми задачами из локальных материалов. Уточните предмет или продиктуйте условие задачи.";
    }
    private boolean isWeatherRequest(String question){
        String q=question==null?"":question.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        return q.matches(".*(погод|температур|дожд|снег|ветер|прогноз|сколько градусов).*");
    }
    private boolean isLiveInfoRequest(String question){
        String q=question==null?"":question.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        return q.matches(".*(погод|температур|дожд|снег|ветер|прогноз|сколько.*врем(?:я|ени)|котор.*час|сейчас.*время|время.*в|проверь.*(номер|телефон)|проверить.*(номер|телефон)|пробей.*(номер|телефон)|информация о.*(номер|телефон)).*");
    }
    private boolean isWebSearchRequest(String question){
        String q=question==null?"":question.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        return q.matches(".*(найди|найти|поищи|ищи|поиск|в интернете|в сети|на разных сайтах|последни.*новост|источники|сайтах|с сайтов).*");
    }
    private boolean isTimeRequest(String question){
        String q=question==null?"":question.toLowerCase(new Locale("ru","RU")).replace("ё","е");
        return q.matches(".*(сколько.*врем\\p{L}*|котор.*час|сейчас.*врем\\p{L}*|врем\\p{L}*|скажи.*час|текуще.*врем\\p{L}*|час.*в).*");
    }
    private void askServer(String question){
        // Offline answers are local and must never wait for network access.
        boolean offlineMode=getSharedPreferences("jarvis_settings",MODE_PRIVATE).getBoolean("offline_mode",false);
        if(offlineMode&&isTimeRequest(question)){
            String result=offlineVoiceAnswer(question);
            synchronized(chatHistory){try{chatHistory.put(new JSONObject().put("role","user").put("content",question));chatHistory.put(new JSONObject().put("role","assistant").put("content",result));}catch(JSONException ignored){}}
            handler.post(()->say(result));
            return;
        }
        if(offlineMode&&isWeatherRequest(question)){
            handler.post(()->say("Сэр, актуальная погода требует подключения к интернету. Включите интернет и повторите вопрос; автономный режим останется включённым."));
            return;
        }
        if(offlineMode&&!isLiveInfoRequest(question)&&!isWebSearchRequest(question)){
            String result=offlineVoiceAnswer(question);
            synchronized(chatHistory){try{chatHistory.put(new JSONObject().put("role","user").put("content",question));chatHistory.put(new JSONObject().put("role","assistant").put("content",result));}catch(JSONException ignored){}}
            handler.post(()->say(result));
            return;
        }
        String answer;
        HttpURLConnection c=null;
        try{
            URL url=new URL("https://jarvis-ai-2xrb.onrender.com/api/chat");
            c=(HttpURLConnection)url.openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            // Bound server wait: a sleeping/cold backend must not leave the voice loop stuck.
            c.setReadTimeout(25000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            JSONObject body=new JSONObject();
            body.put("message",question);
            body.put("deviceTimeZone",TimeZone.getDefault().getID());
            synchronized(chatHistory){body.put("history",new JSONArray(chatHistory.toString()));}
            body.put("research",false);
            body.put("voice",true);
            try(OutputStream os=c.getOutputStream()){os.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            int status=c.getResponseCode();
            InputStream stream=status>=200&&status<300?c.getInputStream():c.getErrorStream();
            if(stream==null)throw new IOException("Empty server response (HTTP "+status+")");
            String raw;
            try(InputStream in=stream;ByteArrayOutputStream buffer=new ByteArrayOutputStream()){
                byte[] chunk=new byte[8192];int count;
                while((count=in.read(chunk))!=-1)buffer.write(chunk,0,count);
                raw=buffer.toString("UTF-8");
            }
            if(!raw.isEmpty()&&raw.trim().startsWith("{")){
                JSONObject json=new JSONObject(raw);
                answer=json.optString("answer",json.optString("error","Не удалось получить ответ."));
            }else if(raw.contains("data:")){
                StringBuilder out=new StringBuilder();
                for(String line:raw.split("\\r?\\n"))if(line.startsWith("data:")){
                    String d=line.substring(5).trim();if("[DONE]".equals(d))continue;
                    try{JSONObject j=new JSONObject(d);String piece=j.optJSONObject("choices")!=null?j.getJSONArray("choices").getJSONObject(0).optJSONObject("delta").optString("content",""):"";out.append(piece);}catch(Exception ignored){}
                }
                answer=out.length()>0?out.toString():raw.trim();
            }else answer=raw.trim().isEmpty()?"Сервис не вернул ответ.":raw.trim();
        }catch(Exception e){
            Log.e(TAG,"API request failed",e);
            answer=(e instanceof java.net.SocketTimeoutException)
                ?"Сервер долго не отвечает. Попробуйте ещё раз или включите автономный режим."
                :"Не удалось связаться с сервером. Проверьте интернет или включите автономный режим.";
        }finally{
            if(c!=null)c.disconnect();
        }
        final String result=answer;
        synchronized(chatHistory){
            try{
                chatHistory.put(new JSONObject().put("role","user").put("content",question));
                chatHistory.put(new JSONObject().put("role","assistant").put("content",result));
                JSONArray trimmed=new JSONArray();
                for(int i=Math.max(0,chatHistory.length()-8);i<chatHistory.length();i++)trimmed.put(chatHistory.optJSONObject(i));
                while(chatHistory.length()>0)chatHistory.remove(0);
                for(int i=0;i<trimmed.length();i++)chatHistory.put(trimmed.optJSONObject(i));
            }catch(JSONException historyError){Log.e(TAG,"conversation history update failed",historyError);}
        }
        handler.post(()->say(result));
    }
    private void say(String text){
        if(text==null||text.trim().isEmpty())return;
        if(!ttsReady||tts==null){
            pendingSpeech=text;
            speaking=false;
            notifyStatus("Получил ответ. Подключаю русский голос Android…");
            if(!stopAfterSpeech)restart();
            return;
        }
        speakNow(text);
    }
    private void speakNow(String text){
        speaking=true;
        handler.removeCallbacks(ttsSpeakWatchdog);
        handler.postDelayed(ttsSpeakWatchdog,90000);
        notifyStatus("Отвечаю голосом…");
        tts.setSpeechRate(1.0f);
        Bundle params=new Bundle();
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,1.0f);
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_PAN,0.0f);
        // Force TTS onto the audible media stream on Android builds that route
        // the default TTS stream to a muted system/notification channel.
        params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,AudioManager.STREAM_MUSIC);
        int result=tts.speak(text,TextToSpeech.QUEUE_FLUSH,params,"jarvis-"+System.currentTimeMillis());
        if(result==TextToSpeech.ERROR){handler.removeCallbacks(ttsSpeakWatchdog);speaking=false;notifyStatus("Не удалось запустить озвучивание. Переключаю голосовой движок…");handler.post(this::switchToNextTtsEngine);}
    }
    private void restart(){if(running&&!speaking)handler.postDelayed(this::startRecognition,200);}
    @Override public void onDestroy(){
        running=false;
        getSharedPreferences("jarvis_voice_state",MODE_PRIVATE).edit().putBoolean("running",false).apply();
        publishVoiceStatus(false,"Голосовая служба остановлена.");handler.removeCallbacks(recognitionWatchdog);handler.removeCallbacks(recognitionResultWatchdog);handler.removeCallbacks(recognitionStartupWatchdog);handler.removeCallbacks(conversationTimeout);handler.removeCallbacks(ttsInitTimeout);handler.removeCallbacks(ttsSpeakWatchdog);handler.removeCallbacksAndMessages(null);
        if(recognizer!=null){recognizer.cancel();recognizer.destroy();recognizer=null;}
        if(tts!=null){tts.stop();tts.shutdown();tts=null;}
        if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();
        if(screenReceiver!=null){try{unregisterReceiver(screenReceiver);}catch(Exception ignored){}screenReceiver=null;}
        stopForeground(true);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
