package ir.smartremote.app;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class EpgProgramAdapter extends RecyclerView.Adapter<EpgProgramAdapter.RowVH> {

    public interface NotifyListener {
        void onToggleNotify(EpgProgram program, int position);
    }

    /** «بگیر» — auto-dial the channel when the program starts. */
    public interface DialListener {
        void onToggleDial(EpgProgram program, int position);
    }

    public interface FollowListener {
        void onFollow(EpgProgram program, int position);
    }

    /** Tapped a program that already belongs to a followed rule: open that rule. */
    public interface FollowedRuleListener {
        void onOpenFollowedRule(FollowedProgram rule);
    }

    private final List<EpgProgram> items = new ArrayList<>();
    private final Set<Integer> expandedPositions = new HashSet<>();
    private final boolean tvFocusEnabled;
    private final NotifyListener notifyListener;
    private DialListener dialListener;
    private FollowListener followListener;
    private FollowedRuleListener followedRuleListener;
    private List<FollowedProgram> followedRules = new ArrayList<>();
    private String channelUid = "";
    private int minDurationMinutes = 0;
    private int activeIndex = -1;

    public EpgProgramAdapter(boolean tvFocusEnabled, NotifyListener notifyListener) {
        this.tvFocusEnabled = tvFocusEnabled;
        this.notifyListener = notifyListener;
    }

    public void setFollowListener(FollowListener followListener) {
        this.followListener = followListener;
    }

    public void setDialListener(DialListener dialListener) {
        this.dialListener = dialListener;
    }

    public void setFollowedRuleListener(FollowedRuleListener listener) {
        this.followedRuleListener = listener;
    }

    /** Rules used to mark already-followed programs inside the schedule. */
    public void setFollowedRules(List<FollowedProgram> rules) {
        this.followedRules = rules != null ? rules : new ArrayList<>();
    }

    /** First rule of this channel matching the program, or null. */
    private FollowedProgram findFollowedRule(EpgProgram program) {
        if (followedRules == null || followedRules.isEmpty() || program == null) return null;
        for (FollowedProgram rule : followedRules) {
            if (rule != null && rule.matches(channelUid, program)) return rule;
        }
        return null;
    }

    public void setMinDurationMinutes(int minDurationMinutes) {
        this.minDurationMinutes = minDurationMinutes;
    }

    public int setPrograms(String channelUid, List<EpgProgram> list, long nowMs, int minDurationMinutes) {
        this.channelUid = channelUid != null ? channelUid : "";
        this.minDurationMinutes = minDurationMinutes;
        items.clear();
        expandedPositions.clear();
        if (list != null) items.addAll(list);

        activeIndex = -1;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).isActiveAt(nowMs)) {
                activeIndex = i;
                break;
            }
        }
        notifyDataSetChanged();

        if (activeIndex >= 0) return activeIndex;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).startMs > nowMs) return i;
        }
        return 0;
    }

    public void refreshLiveState() {
        long nowMs = System.currentTimeMillis();
        activeIndex = -1;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).isActiveAt(nowMs)) {
                activeIndex = i;
                break;
            }
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public RowVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View row = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_epg_program, parent, false);
        if (!tvFocusEnabled) MainActivity.clearFocusRings(row);
        return new RowVH(row);
    }

    @Override
    public void onBindViewHolder(@NonNull RowVH h, int pos) {
        final EpgProgram p = items.get(pos);
        final Context ctx = h.itemView.getContext();
        long now = System.currentTimeMillis();
        boolean isActive = (pos == activeIndex && p.isActiveAt(now));
        boolean isPast = p.endMs <= now;
        boolean isUpcoming = p.startMs > now;

        int minSec = minDurationMinutes > 0 ? minDurationMinutes * 60 : 0;
        long elapsed = now - p.startMs;
        boolean showJustStartedDot = isActive
                && p.durationSeconds >= minSec
                && elapsed >= 0L
                && elapsed < 60_000L;

        // Already followed? Show the chip in its "followed" state and open the rule
        // editor on tap instead of creating a duplicate rule.
        final FollowedProgram followedRule = findFollowedRule(p);
        if (followedRule != null) {
            h.btnFollow.setVisibility(View.VISIBLE);
            h.btnFollow.setBackgroundResource(R.drawable.bg_btn_notify_active);
            h.txtFollowLabel.setText("دنبال‌شده");
            h.txtFollowLabel.setTextColor(0xFFFFFFFF);
            h.imgFollowIcon.setImageResource(R.drawable.ic_follow);
            h.imgFollowIcon.setColorFilter(0xFFFFFFFF);
            h.btnFollow.setOnClickListener(v -> {
                if (followedRuleListener != null) followedRuleListener.onOpenFollowedRule(followedRule);
            });
        } else if (followListener != null) {
            h.btnFollow.setVisibility(View.VISIBLE);
            h.btnFollow.setBackgroundResource(R.drawable.bg_chip_default);
            h.txtFollowLabel.setText("دنبال کردن");
            h.txtFollowLabel.setTextColor(0xFF1F2937);
            h.imgFollowIcon.setImageResource(R.drawable.ic_follow);
            h.imgFollowIcon.setColorFilter(0xFF374151);
            h.btnFollow.setOnClickListener(v -> {
                int adapterPos = h.getBindingAdapterPosition();
                if (adapterPos != RecyclerView.NO_POSITION) {
                    followListener.onFollow(p, adapterPos);
                }
            });
        } else {
            h.btnFollow.setVisibility(View.GONE);
            h.btnFollow.setOnClickListener(null);
        }

        h.txtTimeRange.setText(p.getStartTimeFormatted() + " - " + p.getEndTimeFormatted());
        h.txtDuration.setText(p.getDurationLabel());
        h.txtTitle.setText(p.title);
        h.dotJustStarted.setVisibility(showJustStartedDot ? View.VISIBLE : View.GONE);

        if (p.description != null && !p.description.isEmpty()) {
            h.txtDesc.setText(p.description);
            h.txtDesc.setVisibility(View.VISIBLE);
            boolean expanded = expandedPositions.contains(pos);
            h.txtDesc.setMaxLines(expanded ? 20 : 2);
        } else {
            h.txtDesc.setVisibility(View.GONE);
        }

        if (isActive) {
            h.root.setBackgroundResource(R.drawable.bg_model_selected);
            h.root.setAlpha(1f);
            h.txtLiveBadge.setVisibility(View.VISIBLE);
            h.progressRow.setVisibility(View.VISIBLE);
            h.progressRow.setProgress(p.getProgressPermille(now));
            h.btnNotify.setVisibility(View.GONE);
            h.btnNotify.setOnClickListener(null);
            h.btnDial.setVisibility(View.GONE);
            h.btnDial.setOnClickListener(null);
        } else {
            h.root.setBackgroundResource(R.drawable.bg_model_default);
            h.root.setAlpha(isPast ? 0.58f : 1f);
            h.txtLiveBadge.setVisibility(View.GONE);
            h.progressRow.setVisibility(View.GONE);

            if (isUpcoming && notifyListener != null) {
                boolean scheduled = EpgReminderManager.isScheduled(ctx, channelUid, p.startMs);
                h.btnNotify.setVisibility(View.VISIBLE);
                if (scheduled) {
                    h.btnNotify.setBackgroundResource(R.drawable.bg_btn_notify_active);
                    h.imgNotifyIcon.setImageResource(R.drawable.ic_bell_active);
                    h.imgNotifyIcon.clearColorFilter();
                    h.txtNotifyLabel.setText("یادآور فعال");
                    h.txtNotifyLabel.setTextColor(0xFFFFFFFF);
                } else {
                    h.btnNotify.setBackgroundResource(R.drawable.bg_chip_default);
                    h.imgNotifyIcon.setImageResource(R.drawable.ic_bell);
                    h.imgNotifyIcon.setColorFilter(0xFF374151);
                    h.txtNotifyLabel.setText("خبرم کن");
                    h.txtNotifyLabel.setTextColor(0xFF1F2937);
                }
                h.btnNotify.setOnClickListener(v -> {
                    int adapterPos = h.getBindingAdapterPosition();
                    if (adapterPos != RecyclerView.NO_POSITION) {
                        notifyListener.onToggleNotify(p, adapterPos);
                    }
                });
            } else {
                h.btnNotify.setVisibility(View.GONE);
                h.btnNotify.setOnClickListener(null);
            }

            // «بگیر» — auto-dial the channel number when the program starts.
            if (isUpcoming && dialListener != null) {
                boolean dialScheduled = EpgReminderManager.isDialScheduled(ctx, channelUid, p.startMs);
                h.btnDial.setVisibility(View.VISIBLE);
                if (dialScheduled) {
                    h.btnDial.setBackgroundResource(R.drawable.bg_btn_notify_active);
                    h.imgDialIcon.setColorFilter(0xFFFFFFFF);
                    h.txtDialLabel.setText("بگیر فعال");
                    h.txtDialLabel.setTextColor(0xFFFFFFFF);
                } else {
                    h.btnDial.setBackgroundResource(R.drawable.bg_chip_default);
                    h.imgDialIcon.setColorFilter(0xFF374151);
                    h.txtDialLabel.setText("بگیر");
                    h.txtDialLabel.setTextColor(0xFF1F2937);
                }
                h.btnDial.setOnClickListener(v -> {
                    int adapterPos = h.getBindingAdapterPosition();
                    if (adapterPos != RecyclerView.NO_POSITION) {
                        dialListener.onToggleDial(p, adapterPos);
                    }
                });
            } else {
                h.btnDial.setVisibility(View.GONE);
                h.btnDial.setOnClickListener(null);
            }
        }

        h.root.setOnClickListener(v -> {
            if (p.description == null || p.description.isEmpty()) return;
            int adapterPos = h.getBindingAdapterPosition();
            if (adapterPos == RecyclerView.NO_POSITION) return;
            if (expandedPositions.contains(adapterPos)) {
                expandedPositions.remove(adapterPos);
            } else {
                expandedPositions.add(adapterPos);
            }
            notifyItemChanged(adapterPos);
        });
    }

    static class RowVH extends RecyclerView.ViewHolder {
        final View root;
        final TextView txtTimeRange;
        final TextView txtDuration;
        final TextView txtLiveBadge;
        final View btnFollow;
        final TextView txtFollowLabel;
        final ImageView imgFollowIcon;
        final View btnNotify;
        final ImageView imgNotifyIcon;
        final TextView txtNotifyLabel;
        final View btnDial;
        final ImageView imgDialIcon;
        final TextView txtDialLabel;
        final View dotJustStarted;
        final TextView txtTitle;
        final TextView txtDesc;
        final ProgressBar progressRow;

        RowVH(@NonNull View v) {
            super(v);
            root = v.findViewById(R.id.epgProgramRoot);
            txtTimeRange = v.findViewById(R.id.txtEpgTimeRange);
            txtDuration = v.findViewById(R.id.txtEpgDuration);
            txtLiveBadge = v.findViewById(R.id.txtEpgLiveBadge);
            btnFollow = v.findViewById(R.id.btnEpgFollow);
            txtFollowLabel = v.findViewById(R.id.txtEpgFollowLabel);
            imgFollowIcon = v.findViewById(R.id.imgEpgFollowIcon);
            btnNotify = v.findViewById(R.id.btnEpgNotify);
            imgNotifyIcon = v.findViewById(R.id.imgEpgNotifyIcon);
            txtNotifyLabel = v.findViewById(R.id.txtEpgNotifyLabel);
            btnDial = v.findViewById(R.id.btnEpgDial);
            imgDialIcon = v.findViewById(R.id.imgEpgDialIcon);
            txtDialLabel = v.findViewById(R.id.txtEpgDialLabel);
            dotJustStarted = v.findViewById(R.id.dotEpgJustStarted);
            txtTitle = v.findViewById(R.id.txtEpgTitle);
            txtDesc = v.findViewById(R.id.txtEpgDesc);
            progressRow = v.findViewById(R.id.progressEpgRow);
        }
    }
}
