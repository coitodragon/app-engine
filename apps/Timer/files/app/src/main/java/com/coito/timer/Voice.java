package com.coito.timer;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/** Russian system voice. While it speaks, music (Spotify…) is turned down, not paused. */
class Voice {
    final AudioManager am;
    final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    final AudioFocusRequest focus;
    TextToSpeech tts;
    volatile boolean ready;

    Voice(Context c) {
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build();
        tts = new TextToSpeech(c.getApplicationContext(), st -> {
            if (st != TextToSpeech.SUCCESS) return;
            int r = tts.setLanguage(new Locale("ru", "RU"));
            tts.setAudioAttributes(attrs);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { release(); }
                @Override public void onError(String id) { release(); }
            });
            ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
        });
    }

    void release() { try { am.abandonAudioFocusRequest(focus); } catch (Exception ignored) { } }

    void speak(String text, float rate, float pitch) {
        if (!ready || tts == null || text == null || text.isEmpty()) return;
        try { am.requestAudioFocus(focus); } catch (Exception ignored) { }
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "t" + System.nanoTime());
    }

    void stop() { if (tts != null) tts.stop(); release(); }

    void shutdown() { if (tts != null) { tts.stop(); tts.shutdown(); tts = null; } release(); }
}
