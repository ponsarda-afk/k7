package fr.kawaiiapp.k7audiob;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import org.json.JSONObject;

/**
 * Service de lecture K7 : le vrai lecteur audio vit ici, hors de la page web.
 * Android le garde en vie pendant la lecture (service de premier plan « lecture multimédia »),
 * affiche la notification avec la pochette, gère l'écran verrouillé et les boutons du casque.
 */
public class K7PlaybackService extends MediaSessionService {
    static final String BOOK = "k7book";
    private MediaSession session;
    private final Handler main = new Handler(Looper.getMainLooper());

    // La position est notée ici, là où vit le son : elle tient même si la page est fermée ou figée.
    private void savePos(boolean now) {
        if (session == null) return;
        Player p = session.getPlayer();
        MediaItem it = p.getCurrentMediaItem();
        if (it == null || it.mediaMetadata.extras == null || p.getPlaybackState() == Player.STATE_ENDED) return;
        String book = it.mediaMetadata.extras.getString(BOOK, "");
        if (book.isEmpty()) return;
        try {
            JSONObject o = new JSONObject();
            o.put("file", p.getCurrentMediaItemIndex());
            o.put("t", Math.round(p.getCurrentPosition() / 100.0) / 10.0);
            o.put("last", System.currentTimeMillis());
            SharedPreferences.Editor e = getSharedPreferences("k7player", 0).edit().putString("p:" + book, o.toString());
            if (now) e.commit(); else e.apply(); // commit = écrit sur le disque tout de suite
        } catch (Exception ignored) { }
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (session != null && session.getPlayer().isPlaying()) savePos(false);
            main.postDelayed(this, 3000);
        }
    };

    private final Player.Listener saver = new Player.Listener() {
        @Override
        public void onEvents(Player p, Player.Events ev) {
            if (ev.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !p.getPlayWhenReady()) savePos(true);
            else if (ev.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION)) savePos(false);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        ExoPlayer player = new ExoPlayer.Builder(this)
            // certains MP3 n'ont pas de table de repérage : sans ce réglage, Android repart à zéro au lieu d'aller à la position
            .setMediaSourceFactory(new DefaultMediaSourceFactory(this, new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
            .setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(), true)               // true = pause auto si appel / autre appli audio
            .setHandleAudioBecomingNoisy(true) // pause si on débranche le casque
            .setWakeMode(C.WAKE_MODE_LOCAL)    // le processeur reste éveillé écran éteint
            .setSeekBackIncrementMs(30000)
            .setSeekForwardIncrementMs(30000)
            .build();
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = PendingIntent.getActivity(this, 0, launch,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, player).setSessionActivity(pi).build();
        player.addListener(saver);
        main.postDelayed(ticker, 3000);
    }

    @Nullable
    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        // appli balayée des récentes : on continue si ça joue, sinon on s'arrête proprement
        savePos(true);
        if (session != null) {
            Player p = session.getPlayer();
            if (!p.getPlayWhenReady() || p.getMediaItemCount() == 0) {
                stopSelf();
            }
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(ticker);
        savePos(true);
        if (session != null) {
            session.getPlayer().release();
            session.release();
            session = null;
        }
        super.onDestroy();
    }
}
