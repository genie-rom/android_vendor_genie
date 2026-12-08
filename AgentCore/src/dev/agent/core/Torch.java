package dev.agent.core;

import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;

import org.json.JSONException;
import org.json.JSONObject;

/** The flashlight: the torch of the first camera that has a flash (normally the back one). */
final class Torch {
    private Torch() {}

    /** Turns the flashlight on or off. Returns a one-line result for the model. */
    static String set(Context context, boolean on) {
        CameraManager cm = context.getSystemService(CameraManager.class);
        if (cm == null) return "ERROR: no camera service.";
        try {
            String flashCamera = null;  // the back camera's, else any with a flash
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                if (!Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                flashCamera = id;
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
            }
            if (flashCamera == null) return "ERROR: this phone has no flashlight.";
            cm.setTorchMode(flashCamera, on);
            return on ? "Flashlight is on." : "Flashlight is off.";
        } catch (CameraAccessException | IllegalArgumentException e) {
            // e.g. the camera is in use by an app
            return "ERROR: the flashlight is unavailable right now (" + e.getMessage() + ").";
        }
    }

    static final String NAME = "flashlight";
    static final String DESCRIPTION =
            "Turn the phone's flashlight (torch) on or off. Use this instead of opening an app.";

    static JSONObject schema() throws JSONException {
        return Tool.schema("on", "boolean", "true turns it on, false turns it off");
    }
}
