package ir.smartremote.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.ChannelVH> {

    public static final String PAYLOAD_EPG_TICK = "epg_tick";

    public interface Listener {
        void onDialChannel(ChannelItem channel);
        void onPlayStream(ChannelItem channel, String source);
        void onOpenEpg(ChannelItem channel);
        /** Long-press on the channel preview image: open the zoomable viewer. */
        void onPreviewLongClick(ChannelItem channel);
    }

    private final List<ChannelItem> channels = new ArrayList<>();
    private final ImageCacheManager imageCache;
    private final Listener listener;
    private final boolean tvFocusEnabled;
    private boolean showNextProgram = true;

    // UIDs whose frame/preview image is still being fetched: shown dimmed until updated.
    private final Set<String> pendingUids = new HashSet<>();

    public ChannelAdapter(ImageCacheManager imageCache, Listener listener, boolean tvFocusEnabled) {
        this.imageCache = imageCache;
        this.listener = listener;
        this.tvFocusEnabled = tvFocusEnabled;
        setHasStableIds(true);
    }

    public void setShowNextProgram(boolean show) {
        if (this.showNextProgram != show) {
            this.showNextProgram = show;
            notifyItemRangeChanged(0, channels.size(), PAYLOAD_EPG_TICK);
        }
    }

    public void setChannels(List<ChannelItem> list) {
        channels.clear();
        if (list != null) channels.addAll(list);
        notifyDataSetChanged();
    }

    public List<ChannelItem> getChannels() {
        return channels;
    }

    /** Marks the given channels as still pending (dimmed) during frame/preview capture. */
    public void setPendingUids(Collection<String> uids) {
        pendingUids.clear();
        if (uids != null) pendingUids.addAll(uids);
        notifyDataSetChanged();
    }

    /** Marks one channel as updated: it becomes bright again. */
    public void markUpdated(String uid) {
        pendingUids.remove(uid);
        notifyChannelUpdated(uid);
    }

    /** Clears all pending marks (capture finished): everything is bright again. */
    public void clearPending() {
        if (pendingUids.isEmpty()) return;
        pendingUids.clear();
        notifyDataSetChanged();
    }

    public void notifyChannelUpdated(String uid) {
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).uid.equals(uid)) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    public void notifyEpgUpdated() {
        notifyItemRangeChanged(0, channels.size(), PAYLOAD_EPG_TICK);
    }

    public void notifyEpgUpdated(String uid) {
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).uid.equals(uid)) {
                notifyItemChanged(i, PAYLOAD_EPG_TICK);
                return;
            }
        }
    }

    @Override
    public long getItemId(int position) {
        return channels.get(position).uid.hashCode();
    }

    @Override
    public int getItemCount() {
        return channels.size();
    }

    @NonNull
    @Override
    public ChannelVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        View item = inf.inflate(R.layout.item_channel_card, parent, false);
        if (!tvFocusEnabled) MainActivity.clearFocusRings(item);
        return new ChannelVH(item);
    }

    @Override
    public void onBindViewHolder(@NonNull ChannelVH holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_EPG_TICK)) {
            bindEpgSection(holder, channels.get(position));
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull ChannelVH holder, int position) {
        final ChannelItem ch = channels.get(position);
        holder.txtName.setText(ch.name);

        if (ch.code != null && !ch.code.trim().isEmpty()) {
            holder.txtCodeBadge.setText(ch.code);
            holder.txtCodeBadge.setVisibility(View.VISIBLE);
        } else {
            holder.txtCodeBadge.setVisibility(View.GONE);
        }

        // Not-yet-updated images are dimmed; updated ones are full brightness.
        holder.imgThumb.setAlpha(pendingUids.contains(ch.uid) ? 0.35f : 1f);

        // Thumbnail box is 16:9: height derived from the card width.
        imageCache.loadChannelThumbnail(ch, holder.imgThumb);
        imageCache.loadChannelLogo(ch, holder.imgLogo);
        bindEpgSection(holder, ch);

        // Tap = switch the TV to this channel; hold = enlarge (zoomable viewer).
        // The click listener is required: with only a long-click listener the
        // view would swallow taps and the dial would never fire.
        View.OnClickListener previewClick = v -> listener.onDialChannel(ch);
        View.OnLongClickListener previewLongClick = v -> {
            listener.onPreviewLongClick(ch);
            return true;
        };
        holder.imgThumb.setOnClickListener(previewClick);
        holder.imgThumb.setOnLongClickListener(previewLongClick);
        holder.thumbContainer.setOnClickListener(previewClick);
        holder.thumbContainer.setOnLongClickListener(previewLongClick);

        holder.dialArea.setOnClickListener(v -> listener.onDialChannel(ch));
        holder.btnTelewebion.setOnClickListener(v -> listener.onPlayStream(ch, "telewebion"));
        holder.btnSepehr.setOnClickListener(v -> listener.onPlayStream(ch, "sepehr"));
        holder.btnChannelEpg.setOnClickListener(v -> listener.onOpenEpg(ch));
    }

    private void bindEpgSection(ChannelVH holder, ChannelItem ch) {
        // The current program line is always visible (like the "بعدی" line):
        // keep the row height and show a dash when nothing is known yet.
        String current = ch.program != null && !ch.program.trim().isEmpty() ? ch.program : "—";
        holder.txtProgram.setText(current);
        holder.dotJustStarted.setVisibility(ch.hasValidEpg && ch.isJustStarted ? View.VISIBLE : View.GONE);

        if (ch.hasValidEpg && ch.programProgress >= 0) {
            holder.progressCurrentProgram.setVisibility(View.VISIBLE);
            holder.progressCurrentProgram.setProgress(ch.programProgress);
        } else {
            // Keep the 3.5dp slot so neighbouring cards in the same grid row
            // keep identical line spacing (no jumping dividers / text).
            holder.progressCurrentProgram.setVisibility(View.INVISIBLE);
        }

        if (showNextProgram && ch.nextProgram != null && !ch.nextProgram.trim().isEmpty()) {
            holder.txtNextProgram.setText("بعدی: " + ch.nextProgram);
            holder.txtNextProgram.setVisibility(View.VISIBLE);
        } else if (showNextProgram) {
            // Reserve the line height so a card without a "next" entry is not shorter.
            holder.txtNextProgram.setText(" ");
            holder.txtNextProgram.setVisibility(View.INVISIBLE);
        } else {
            holder.txtNextProgram.setVisibility(View.GONE);
        }
    }

    static class ChannelVH extends RecyclerView.ViewHolder {
        final View dialArea;
        final View thumbContainer;
        final ImageView imgThumb;
        final ProgressBar progressCurrentProgram;
        final ImageView imgLogo;
        final TextView txtCodeBadge;
        final TextView txtName;
        final View dotJustStarted;
        final TextView txtProgram;
        final TextView txtNextProgram;
        final View btnTelewebion;
        final View btnSepehr;
        final ImageButton btnChannelEpg;

        ChannelVH(@NonNull View v) {
            super(v);
            dialArea = v.findViewById(R.id.dialArea);
            thumbContainer = v.findViewById(R.id.thumbContainer);
            imgThumb = v.findViewById(R.id.imgChannelThumb);
            progressCurrentProgram = v.findViewById(R.id.progressCurrentProgram);
            imgLogo = v.findViewById(R.id.imgChannelLogo);
            txtCodeBadge = v.findViewById(R.id.txtCodeBadge);
            txtName = v.findViewById(R.id.txtChannelName);
            dotJustStarted = v.findViewById(R.id.dotJustStarted);
            txtProgram = v.findViewById(R.id.txtProgramTitle);
            txtNextProgram = v.findViewById(R.id.txtNextProgram);
            btnTelewebion = v.findViewById(R.id.btnPlayTelewebion);
            btnSepehr = v.findViewById(R.id.btnPlaySepehr);
            btnChannelEpg = v.findViewById(R.id.btnChannelEpg);
        }
    }
}
