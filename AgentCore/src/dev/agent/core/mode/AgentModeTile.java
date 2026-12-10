/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.mode;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

import com.android.internal.statusbar.IStatusBarService;

import dev.agent.core.HomeActivity;
import dev.agent.core.R;

/**
 * "Agent mode" in Quick Settings, for leaving hand mode from the shade (agent
 * mode has no shade, so the tile is only ever seen in hand mode). A tap
 * switches to agent mode and closes the shade on the orb.
 */
public final class AgentModeTile extends TileService {
    private static final String TAG = "AgentCore";
    private static final String PREFS = "mode";
    private static final String TILE_ADDED = "tile_added";

    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(getString(R.string.agent_mode));
        tile.setSubtitle(getString(R.string.agent_mode_subtitle));
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_agent_mode));
        tile.setState(Mode.isHand(this) ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        Mode.showAgent(this);
        // Closes the shade; the orb is already on its way (Mode.setAgent).
        PendingIntent orb = PendingIntent.getActivity(this, 0,
                new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        startActivityAndCollapse(orb);
    }

    /**
     * Adds the tile to the shade, once, through the status bar service (what
     * `cmd statusbar add-tile` does). SystemUI owns the tile list and reverts
     * direct edits of Settings.Secure "sysui_qs_tiles". After this the owner's
     * own arrangement wins: removing the tile keeps it removed.
     */
    public static void addToShadeOnce(Context context) {
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(TILE_ADDED, false)) return;
        try {
            IStatusBarService bar = IStatusBarService.Stub.asInterface(ServiceManager.getService("statusbar"));
            if (bar == null) return;
            bar.addTile(new ComponentName(context, AgentModeTile.class));
            prefs.edit().putBoolean(TILE_ADDED, true).apply();
            Log.i(TAG, "agent mode tile added to quick settings");
        } catch (RemoteException | SecurityException e) {
            Log.w(TAG, "agent mode tile: could not add it to quick settings", e);
        }
    }
}
