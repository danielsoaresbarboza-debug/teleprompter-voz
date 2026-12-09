package br.ponto.teleprompter;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/** Ponto · teleprompter. WebView que abre o site do GitHub Pages (atualiza sozinho) + partes nativas:
 *  voz (SpeechRecognizer), S Pen (Air actions → teclas F1..F7), câmera/microfone, tela inteira, salvar na galeria. */
public class MainActivity extends Activity {
  static final String HOME = "https://danielsoaresbarboza-debug.github.io/teleprompter-voz/";
  static final String HOST = "danielsoaresbarboza-debug.github.io";
  static final String PATH = "/teleprompter-voz";
  WebView web;
  ValueCallback<Uri[]> fileCb;
  PermissionRequest permPend;
  final Handler ui = new Handler(Looper.getMainLooper());

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    // texto pode subir até a borda de cima, inclusive em volta da câmera frontal
    WindowManager.LayoutParams lp = getWindow().getAttributes();
    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    getWindow().setAttributes(lp);
    web = new WebView(this);
    setContentView(web);
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setDatabaseEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    s.setAllowFileAccess(false);
    int vc = 1;
    try { vc = (int) getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode(); } catch (Exception e) {}
    s.setUserAgentString(s.getUserAgentString() + " PontoAPK/" + vc);
    web.addJavascriptInterface(new Ponte(), "PontoAPK");
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        Uri u = r.getUrl();
        if ("https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith(PATH)) return false;
        abrirFora(u.toString()); return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (fileCb != null) fileCb.onReceiveValue(null);
        fileCb = cb;
        try { startActivityForResult(p.createIntent(), 7); } catch (ActivityNotFoundException e) { fileCb = null; return false; }
        return true;
      }
      /** câmera e microfone para a página (getUserMedia) */
      @Override public void onPermissionRequest(PermissionRequest req) {
        ui.post(() -> {
          ArrayList<String> faltam = new ArrayList<>();
          for (String r : req.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) faltam.add(Manifest.permission.CAMERA);
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) faltam.add(Manifest.permission.RECORD_AUDIO);
          }
          if (faltam.isEmpty()) req.grant(req.getResources());
          else { permPend = req; requestPermissions(faltam.toArray(new String[0]), 11); }
        });
      }
    });
    if (b != null) web.restoreState(b); else web.loadUrl(HOME);
  }

  void abrirFora(String url) {
    try { Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
    catch (Exception e) { Toast.makeText(this, "Não foi possível abrir", Toast.LENGTH_SHORT).show(); }
  }
  void js(String code) { ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); }); }

  /* ---------------- voz: SpeechRecognizer contínuo ---------------- */
  SpeechRecognizer sr; boolean ouvindo = false; String lingua = "pt-BR"; int resId = 0; boolean mudo = false;
  final int[] fluxos = { AudioManager.STREAM_MUSIC, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM };

  /** silencia o bip de início/fim do reconhecimento enquanto estiver ouvindo */
  void silenciar(boolean on) {
    if (on == mudo) return; mudo = on;
    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
    for (int f : fluxos) { try { am.adjustStreamVolume(f, on ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0); } catch (Exception e) {} }
  }
  Intent intentVoz() {
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lingua);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lingua);
    i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
    i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
    i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
    i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
    i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
    i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60000);
    return i;
  }
  void criarSr() {
    if (sr != null) { try { sr.destroy(); } catch (Exception e) {} }
    sr = SpeechRecognizer.createSpeechRecognizer(this);
    sr.setRecognitionListener(new RecognitionListener() {
      public void onReadyForSpeech(Bundle p) { js("window.__falaEstado&&__falaEstado('on')"); }
      public void onBeginningOfSpeech() {}
      long rmsT = 0;
      public void onRmsChanged(float v) { long t = System.currentTimeMillis(); if (t - rmsT > 120) { rmsT = t; js("window.__falaNivel&&__falaNivel(" + v + ")"); } }
      public void onBufferReceived(byte[] b) {}
      public void onEndOfSpeech() {}
      public void onEvent(int t, Bundle p) {}
      public void onPartialResults(Bundle r) { entregar(r, false); }
      public void onResults(Bundle r) { entregar(r, true); resId++; reiniciar(80); }
      public void onError(int e) {
        if (!ouvindo) return;
        if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { js("__falaEstado('negado')"); ouvindo = false; silenciar(false); return; }
        if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) js("__falaEstado('rede')");
        if (e == SpeechRecognizer.ERROR_AUDIO) js("__falaEstado('mic')");
        resId++;
        if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_CLIENT) { ui.postDelayed(() -> { if (ouvindo) { criarSr(); comecar(); } }, 400); }
        else reiniciar(e == SpeechRecognizer.ERROR_NETWORK ? 1500 : 120);
      }
    });
  }
  void entregar(Bundle r, boolean fin) {
    ArrayList<String> l = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
    if (l == null || l.isEmpty() || l.get(0) == null || l.get(0).isEmpty()) return;
    js("window.__fala&&__fala(" + resId + "," + JSONObject.quote(l.get(0)) + "," + fin + ")");
  }
  void comecar() { try { sr.startListening(intentVoz()); } catch (Exception e) { reiniciar(400); } }
  void reiniciar(int ms) { ui.postDelayed(() -> { if (ouvindo) comecar(); }, ms); }
  void ouvir(boolean on) {
    if (on) {
      if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 12); return; }
      ouvindo = true; silenciar(true);
      if (sr == null) criarSr();
      comecar();
    } else {
      ouvindo = false;
      if (sr != null) { try { sr.cancel(); } catch (Exception e) {} }
      ui.postDelayed(() -> { if (!ouvindo) silenciar(false); }, 300);
      js("window.__falaEstado&&__falaEstado('off')");
    }
  }

  /* ---------------- S Pen pelo controle de mídia ----------------
   * As Air actions de mídia (1 toque = play/pause, 2 toques = próxima) vão para o app que está "tocando".
   * Durante a leitura o app vira um player: sessão de mídia ativa + áudio mudo em loop. */
  MediaSession ms; AudioTrack mudoTrack; AudioFocusRequest foco;
  void midia(boolean on, String titulo) {
    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
    if (on) {
      if (ms == null) {
        ms = new MediaSession(this, "Ponto");
        ms.setCallback(new MediaSession.Callback() {
          @Override public void onPlay() { js("window.__spen&&__spen('click','mídia')"); }
          @Override public void onPause() { js("window.__spen&&__spen('click','mídia')"); }
          @Override public void onSkipToNext() { js("window.__spen&&__spen('double_click','mídia')"); }
          @Override public void onSkipToPrevious() { js("window.__spen&&__spen('swipe_left','mídia')"); }
        });
      }
      ms.setPlaybackState(new PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
        .setState(PlaybackState.STATE_PLAYING, 0, 1f).build());
      ms.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, titulo == null || titulo.isEmpty() ? "Ponto" : titulo).putString(MediaMetadata.METADATA_KEY_ARTIST, "Ponto · teleprompter").build());
      ms.setActive(true);
      AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
      if (foco == null) foco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(aa).setOnAudioFocusChangeListener(f -> {}).build();
      try { am.requestAudioFocus(foco); } catch (Exception e) {}
      if (mudoTrack == null) {
        try {
          int n = 8000; short[] zeros = new short[n];
          mudoTrack = new AudioTrack.Builder().setAudioAttributes(aa)
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(8000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build();
          mudoTrack.write(zeros, 0, n);
          mudoTrack.setLoopPoints(0, n, -1);
          mudoTrack.play();
        } catch (Exception e) { mudoTrack = null; }
      }
    } else {
      if (mudoTrack != null) { try { mudoTrack.stop(); mudoTrack.release(); } catch (Exception e) {} mudoTrack = null; }
      if (ms != null) { ms.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 1f).setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE).build()); }
      if (foco != null) { try { am.abandonAudioFocusRequest(foco); } catch (Exception e) {} }
    }
  }

  /* ---------------- tela inteira e tela acesa ---------------- */
  void telaCheia(boolean on) {
    if (Build.VERSION.SDK_INT >= 30) {
      WindowInsetsController c = getWindow().getInsetsController();
      if (c == null) return;
      if (on) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
      else c.show(WindowInsets.Type.systemBars());
    } else {
      getWindow().getDecorView().setSystemUiVisibility(on ? (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE) : 0);
    }
  }

  /* ---------------- salvar arquivos grandes em partes ---------------- */
  static class Saida { Uri uri; OutputStream os; String nome; String mime; }
  final Map<Integer, Saida> saidas = new HashMap<>(); int saidaSeq = 0;

  class Ponte {
    @JavascriptInterface public boolean temVoz() { return SpeechRecognizer.isRecognitionAvailable(MainActivity.this); }
    @JavascriptInterface public void ouvir(boolean on, String lang) { if (lang != null && !lang.isEmpty()) lingua = lang; ui.post(() -> MainActivity.this.ouvir(on)); }
    @JavascriptInterface public void telaCheia(boolean on) { ui.post(() -> MainActivity.this.telaCheia(on)); }
    @JavascriptInterface public void telaAcesa(boolean on) { ui.post(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }); }
    @JavascriptInterface public void abrir(String url) { ui.post(() -> abrirFora(url)); }
    @JavascriptInterface public void midia(boolean on, String titulo) { ui.post(() -> MainActivity.this.midia(on, titulo)); }
    @JavascriptInterface public int salvarIni(String nome, String mime) throws Exception {
      ContentValues cv = new ContentValues();
      cv.put(MediaStore.MediaColumns.DISPLAY_NAME, nome);
      cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
      Uri col; String pasta;
      if (mime.startsWith("video/")) { col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI; pasta = Environment.DIRECTORY_MOVIES + "/Ponto"; }
      else if (mime.startsWith("audio/")) { col = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI; pasta = Environment.DIRECTORY_MUSIC + "/Ponto"; }
      else { col = MediaStore.Downloads.EXTERNAL_CONTENT_URI; pasta = Environment.DIRECTORY_DOWNLOADS + "/Ponto"; }
      if (Build.VERSION.SDK_INT >= 29) { cv.put(MediaStore.MediaColumns.RELATIVE_PATH, pasta); cv.put(MediaStore.MediaColumns.IS_PENDING, 1); }
      Saida sd = new Saida(); sd.nome = nome; sd.mime = mime;
      sd.uri = getContentResolver().insert(col, cv);
      if (sd.uri == null) throw new Exception("sem acesso ao armazenamento");
      sd.os = getContentResolver().openOutputStream(sd.uri);
      int id = ++saidaSeq; saidas.put(id, sd); return id;
    }
    @JavascriptInterface public void salvarParte(int id, String b64) throws Exception {
      Saida sd = saidas.get(id); if (sd == null) throw new Exception("arquivo fechado");
      sd.os.write(Base64.decode(b64, Base64.DEFAULT));
    }
    @JavascriptInterface public void salvarFim(int id, boolean compartilhar) throws Exception {
      Saida sd = saidas.remove(id); if (sd == null) return;
      sd.os.close();
      if (Build.VERSION.SDK_INT >= 29) { ContentValues cv = new ContentValues(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0); getContentResolver().update(sd.uri, cv, null, null); }
      final Uri u = sd.uri; final String mime = sd.mime; final String nome = sd.nome;
      ui.post(() -> {
        if (compartilhar) {
          Intent i = new Intent(Intent.ACTION_SEND); i.setType(mime); i.putExtra(Intent.EXTRA_STREAM, u); i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          try { startActivity(Intent.createChooser(i, "Compartilhar " + nome)); } catch (Exception e) {}
        } else {
          String onde = mime.startsWith("video/") ? "Filmes/Ponto (galeria)" : mime.startsWith("audio/") ? "Música/Ponto" : "Downloads/Ponto";
          Toast.makeText(MainActivity.this, "Salvo em " + onde + ": " + nome, Toast.LENGTH_LONG).show();
        }
      });
    }
  }

  /* ---------------- S Pen (Air actions) e teclas ---------------- */
  @Override public boolean dispatchKeyEvent(KeyEvent e) {
    String g = null;
    switch (e.getKeyCode()) {
      case KeyEvent.KEYCODE_F1: g = "click"; break;
      case KeyEvent.KEYCODE_F2: g = "double_click"; break;
      case KeyEvent.KEYCODE_F3: g = "swipe_left"; break;
      case KeyEvent.KEYCODE_F4: g = "swipe_right"; break;
      case KeyEvent.KEYCODE_F5: g = "swipe_up"; break;
      case KeyEvent.KEYCODE_F6: g = "swipe_down"; break;
      case KeyEvent.KEYCODE_F7: g = "circle_cw"; break;
      case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK: g = "click"; break;
      case KeyEvent.KEYCODE_MEDIA_NEXT: g = "double_click"; break;
      case KeyEvent.KEYCODE_MEDIA_PREVIOUS: g = "swipe_left"; break;
    }
    if (g != null) {
      String via = e.getKeyCode() >= KeyEvent.KEYCODE_F1 && e.getKeyCode() <= KeyEvent.KEYCODE_F12 ? "Ações do app" : "tecla de mídia";
      if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) js("window.__spen&&__spen('" + g + "','" + via + "')");
      return true;
    }
    return super.dispatchKeyEvent(e);
  }

  @Override public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
    if (rc == 11 && permPend != null) {
      boolean ok = true; for (int x : g) if (x != PackageManager.PERMISSION_GRANTED) ok = false;
      if (ok) permPend.grant(permPend.getResources()); else permPend.deny();
      permPend = null;
    }
    if (rc == 12) {
      if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) ouvir(true); else js("window.__falaEstado&&__falaEstado('negado')");
    }
  }
  @Override protected void onActivityResult(int rc, int res, Intent d) {
    if (rc == 7 && fileCb != null) { fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, d)); fileCb = null; }
  }
  @Override protected void onPause() { super.onPause(); if (ouvindo) { ouvindo = false; if (sr != null) try { sr.cancel(); } catch (Exception e) {} silenciar(false); } }
  @Override protected void onDestroy() { silenciar(false); midia(false, ""); if (ms != null) ms.release(); if (sr != null) sr.destroy(); super.onDestroy(); }
  @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
  @Override public void onBackPressed() {
    web.evaluateJavascript("(function(){try{return window.__voltar?__voltar():0}catch(e){return 0}})()", r -> { if (!"1".equals(r)) MainActivity.super.onBackPressed(); });
  }
}
