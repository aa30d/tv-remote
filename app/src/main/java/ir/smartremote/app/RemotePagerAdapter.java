package ir.smartremote.app;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import ir.smartremote.app.ir.IrManager;

/**
 * Four-page ViewPager2 adapter for the floating remote control panel:
 * Page 0: Numeric keypad (1-9, 0, Info, Exit, List, Back, Home, Settings)
 * Page 1: Directional Pad (Up, Down, Left, Right, OK)
 * Page 2: Extra IR buttons restored from divested-mobile/irremote
 *         (Vol, Mute, Input/SRC, Info, Guide, Smart, Last, CC, Sleep, Disp,
 *          Fav, Clear, Back, Help, Lang, Msg, Game, Power On/Off)
 * Page 3: Media + color buttons (Play, Pause, Stop, Rec, Rwd, Ffwd,
 *         Prev, Next, Red, Green, Blue, Yellow, Menu, Home, List, Setting)
 */
public class RemotePagerAdapter extends RecyclerView.Adapter<RemotePagerAdapter.PageVH> {

    private final IrManager irManager;

    public RemotePagerAdapter(IrManager irManager) {
        this.irManager = irManager;
    }

    @Override
    public int getItemViewType(int position) {
        return position;
    }

    @Override
    public int getItemCount() {
        return 4;
    }

    @NonNull
    @Override
    public PageVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inf = LayoutInflater.from(parent.getContext());
        int layout;
        if (viewType == 0) {
            layout = R.layout.page_remote_numpad;
        } else if (viewType == 1) {
            layout = R.layout.page_remote_dpad;
        } else if (viewType == 2) {
            layout = R.layout.page_remote_extra;
        } else {
            layout = R.layout.page_remote_media;
        }
        View view = inf.inflate(layout, parent, false);
        return new PageVH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PageVH holder, int position) {
        View root = holder.itemView;
        if (position == 0) {
            bindKey(root, R.id.key0, IrManager.ID_DIGIT_0, false);
            bindKey(root, R.id.key1, IrManager.ID_DIGIT_1, false);
            bindKey(root, R.id.key2, IrManager.ID_DIGIT_2, false);
            bindKey(root, R.id.key3, IrManager.ID_DIGIT_3, false);
            bindKey(root, R.id.key4, IrManager.ID_DIGIT_4, false);
            bindKey(root, R.id.key5, IrManager.ID_DIGIT_5, false);
            bindKey(root, R.id.key6, IrManager.ID_DIGIT_6, false);
            bindKey(root, R.id.key7, IrManager.ID_DIGIT_7, false);
            bindKey(root, R.id.key8, IrManager.ID_DIGIT_8, false);
            bindKey(root, R.id.key9, IrManager.ID_DIGIT_9, false);
            // Channel swap was replaced by Info / Exit (page 3 keeps Exit's old slot as Back).
            bindKey(root, R.id.keyInfoPad, IrManager.ID_INFO, false);
            bindKey(root, R.id.keyExitPad, IrManager.ID_EXIT, false);
            bindKey(root, R.id.keyList, IrManager.ID_LIST, false);
            bindKey(root, R.id.keyBack, IrManager.ID_BACK, false);
            bindKey(root, R.id.keyHome, IrManager.ID_HOME, false);
            bindKey(root, R.id.keySettings, IrManager.ID_SETTING, false);
        } else if (position == 1) {
            bindKey(root, R.id.dpadUp, IrManager.ID_NAV_UP, true);
            bindKey(root, R.id.dpadDown, IrManager.ID_NAV_DOWN, true);
            bindKey(root, R.id.dpadLeft, IrManager.ID_NAV_LEFT, true);
            bindKey(root, R.id.dpadRight, IrManager.ID_NAV_RIGHT, true);
            bindKey(root, R.id.dpadOk, IrManager.ID_NAV_OK, false);
        } else if (position == 2) {
            bindKey(root, R.id.keyVolUp, IrManager.ID_VOL_UP, true);
            bindKey(root, R.id.keyVolDown, IrManager.ID_VOL_DOWN, true);
            bindKey(root, R.id.keyMute, IrManager.ID_MUTE, false);
            bindKey(root, R.id.keySrc, IrManager.ID_SRC, false);
            bindKey(root, R.id.keyInfo, IrManager.ID_INFO, false);
            bindKey(root, R.id.keyGuide, IrManager.ID_GUIDE, false);
            bindKey(root, R.id.keySmart, IrManager.ID_SMART, false);
            bindKey(root, R.id.keyLast, IrManager.ID_LAST, false);
            bindKey(root, R.id.keyCc, IrManager.ID_CC, false);
            bindKey(root, R.id.keySleep, IrManager.ID_SLEEP, false);
            bindKey(root, R.id.keyDisp, IrManager.ID_DISP, false);
            bindKey(root, R.id.keyFav, IrManager.ID_FAV, false);
            bindKey(root, R.id.keyClear, IrManager.ID_CLEAR, false);
            bindKey(root, R.id.keyBackExtra, IrManager.ID_BACK, false);
            bindKey(root, R.id.keyHelp, IrManager.ID_HELP, false);
            bindKey(root, R.id.keyLang, IrManager.ID_LANG, false);
            bindKey(root, R.id.keyMsg, IrManager.ID_MSG, false);
            bindKey(root, R.id.keyGame, IrManager.ID_GAME, false);
            bindKey(root, R.id.keyPowerOn, IrManager.ID_POWER_ON, false);
            bindKey(root, R.id.keyPowerOff, IrManager.ID_POWER_OFF, false);
        } else {
            bindKey(root, R.id.keyPlay, IrManager.ID_PLAY, false);
            bindKey(root, R.id.keyPause, IrManager.ID_PAUSE, false);
            bindKey(root, R.id.keyStop, IrManager.ID_STOP, false);
            bindKey(root, R.id.keyRec, IrManager.ID_REC, false);
            bindKey(root, R.id.keyRwd, IrManager.ID_RWD, true);
            bindKey(root, R.id.keyFfwd, IrManager.ID_FFWD, true);
            bindKey(root, R.id.keyPrev, IrManager.ID_PREV, false);
            bindKey(root, R.id.keyNext, IrManager.ID_NEXT, false);
            bindKey(root, R.id.keyRed, IrManager.ID_RED, false);
            bindKey(root, R.id.keyGreen, IrManager.ID_GREEN, false);
            bindKey(root, R.id.keyBlue, IrManager.ID_BLUE, false);
            bindKey(root, R.id.keyYellow, IrManager.ID_YELLOW, false);
            bindKey(root, R.id.keyMenu2, IrManager.ID_MENU, false);
            bindKey(root, R.id.keyHome2, IrManager.ID_HOME, false);
            bindKey(root, R.id.keyList2, IrManager.ID_LIST, false);
            bindKey(root, R.id.keySetting2, IrManager.ID_SETTING, false);
        }
    }

    private void bindKey(View root, int viewId, int buttonId, boolean allowRepeat) {
        View v = root.findViewById(viewId);
        if (v != null) {
            v.setOnTouchListener(irManager.createButtonTouchListener(buttonId, allowRepeat));
            // TV (D-Pad): DPAD_CENTER/ENTER triggers performClick(), not touch.
            v.setOnClickListener(click -> irManager.sendButtonOnce(buttonId));
        }
    }

    static class PageVH extends RecyclerView.ViewHolder {
        PageVH(@NonNull View itemView) {
            super(itemView);
        }
    }
}
