/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;

import dev.agent.core.tools.Primitive;

import org.json.JSONObject;

/**
 * The camera service (CameraManager, served by cameraserver). Android has no shell
 * command for the torch, so it needs this primitive. Ops:
 *   torch  {on}: the flash of the back camera, else of any camera that has one
 */
public final class CameraPrimitive implements Primitive {
    private final Context context;

    public CameraPrimitive(Context context) { this.context = context; }

    @Override
    public String run(JSONObject call) throws Exception {
        if (!"torch".equals(call.optString("op"))) {
            return "ERROR: camera has no op \"" + call.optString("op") + "\"";
        }
        return torch(call.optBoolean("on"));
    }

    private String torch(boolean on) throws Exception {
        CameraManager cm = context.getSystemService(CameraManager.class);
        if (cm == null) return "ERROR: no camera service.";
        String flashCamera = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            if (!Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
            flashCamera = id;
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
        }
        if (flashCamera == null) return "ERROR: this phone has no flashlight.";
        try {
            cm.setTorchMode(flashCamera, on);
        } catch (CameraAccessException | IllegalArgumentException e) {
            return "ERROR: the flashlight is unavailable right now (" + e.getMessage() + ").";
        }
        return on ? "Flashlight is on." : "Flashlight is off.";
    }
}
