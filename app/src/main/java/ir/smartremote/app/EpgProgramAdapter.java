package ir.smartremote.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class EpgProgramAdapter extends RecyclerView.Adapter<EpgProgramAdapter.RowVH> {

    private final List<EpgProgram> items = new ArrayList<>();
    private final Set<Integer> expandedPositions = new HashSet<>();
    private final boolean tvFocusEnabled;
    private int activeIndex = -1;

    public EpgProgramAdapter(boolean tvFocusEnabled) {
        this.tvFocusEnabled = tvFocusEnabled;
    }

    public int setPrograms(List<EpgProgram> list, long nowMs) {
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
        EpgProgram p = items.get(pos);
        long now = System.currentTimeMillis();
        boolean isActive = (pos == activeIndex && p.isActiveAt(now));
        boolean isPast = p.endMs <= now;

        h.txtTimeRange.setText(p.getStartTimeFormatted() + " - " + p.getEndTimeFormatted());
        h.txtDuration.setText(p.getDurationLabel());
        h.txtTitle.setText(p.title);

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
        } else {
            h.root.setBackgroundResource(R.drawable.bg_model_default);
            h.root.setAlpha(isPast ? 0.58f : 1f);
            h.txtLiveBadge.setVisibility(View.GONE);
            h.progressRow.setVisibility(View.GONE);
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
        final TextView txtTitle;
        final TextView txtDesc;
        final ProgressBar progressRow;

        RowVH(@NonNull View v) {
            super(v);
            root = v.findViewById(R.id.epgProgramRoot);
            txtTimeRange = v.findViewById(R.id.txtEpgTimeRange);
            txtDuration = v.findViewById(R.id.txtEpgDuration);
            txtLiveBadge = v.findViewById(R.id.txtEpgLiveBadge);
            txtTitle = v.findViewById(R.id.txtEpgTitle);
            txtDesc = v.findViewById(R.id.txtEpgDesc);
            progressRow = v.findViewById(R.id.progressEpgRow);
        }
    }
}
