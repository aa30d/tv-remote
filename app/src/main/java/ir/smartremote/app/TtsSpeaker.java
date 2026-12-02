package ir.smartremote.app;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.util.Locale;

/**
 * Small helper that reads a program name aloud through the phone's
 * TextToSpeech engine when the user enables the "TTS" notification mode.
 *
 * <p>The engine is created lazily, kept in a static field so it is not garbage
 * collected while speaking, and shut down once the utterance finishes.</p>
 */
public final class TtsSpeaker {
    private static final String TAG = "TtsSpeaker";
    private static final String UTTERANCE_ID = "epg_reminder_tts";

    private static TextToSpeech engine;

    private TtsSpeaker() {
    }

    public static void speak(final Context context, final String text) {
        if (text == null || text.trim().isEmpty()) return;
        final Context app = context.getApplicationContext();
        try {
            if (engine != null) {
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID);
                return;
            }
            final TextToSpeech[] holder = new TextToSpeech[1];
            holder[0] = new TextToSpeech(app, status -> {
                TextToSpeech tts = holder[0];
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    Log.w(TAG, "TextToSpeech init failed: " + status);
                    shutdown();
                    return;
                }
                engine = tts;
                int res = tts.setLanguage(new Locale("fa", "IR"));
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    res = tts.setLanguage(Locale.getDefault());
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.US);
                    }
                }
                tts.setSpeechRate(0.95f);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        shutdown();
                    }

                    @Override
                    public void onError(String utteranceId) {
                        shutdown();
                    }
                });
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID);
            });
        } catch (Exception e) {
            Log.w(TAG, "TTS speak failed", e);
        }
    }

    private static void shutdown() {
        TextToSpeech tts = engine;
        engine = null;
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
        }
    }
}
