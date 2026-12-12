package net.kdt.pojavlaunch.customcontrols;

import android.view.KeyEvent;

import com.google.gson.JsonSyntaxException;

import net.kdt.pojavlaunch.LwjglGlfwKeycode;
import net.kdt.pojavlaunch.Tools;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.lwjgl.glfw.CallbackBridge;

import java.io.IOException;
import java.util.ArrayList;

public class LayoutConverter {
    public static CustomControls loadAndConvertIfNecessary(String jsonPath) throws IOException, JsonSyntaxException {

        String jsonLayoutData = Tools.read(jsonPath);
        try {
            JSONObject layoutJobj = new JSONObject(jsonLayoutData);

            if (!layoutJobj.has("version")) { //v1 layout
                CustomControls layout = LayoutConverter.convertV1Layout(layoutJobj);
                layout.save(jsonPath);
                return layout;
            } else {
                int version = layoutJobj.getInt("version");
                if (version == 1) {
                    // Explicit v1 marker; the no-"version" branch above handles
                    // the common legacy files.
                    CustomControls layout = LayoutConverter.convertV1Layout(layoutJobj);
                    layout.save(jsonPath);
                    return layout;
                }
                if (version == 2) {
                    CustomControls layout = LayoutConverter.convertV2Layout(layoutJobj);
                    layout.save(jsonPath);
                    return layout;
                }
                if (version == 3 || version == 4 || version == 5) {
                    return LayoutConverter.convertV3_4Layout(layoutJobj);
                }
                if (version == 6 || version == 7) {
                    return convertV6_7Layout(layoutJobj);
                }
                else if (version == 8) {
                    return Tools.GLOBAL_GSON.fromJson(jsonLayoutData, CustomControls.class);
                }
                else if (version >= 9) {
                    // Mojo/CS launchers moved to v9+, which stores Android
                    // KeyEvent keycodes instead of GLFW ones. Import them as v8.
                    return convertV9Layout(layoutJobj);
                }
            }
            if (layoutJobj.has("mControlDataList")) {
                // Unknown/foreign version: still import the controls instead of
                // rejecting the whole file, keeping the keycodes as they are.
                CustomControls layout = Tools.GLOBAL_GSON.fromJson(jsonLayoutData, CustomControls.class);
                if (layout != null && layout.mControlDataList != null) {
                    layout.version = 8;
                    return layout;
                }
            }
            return null;
        } catch (JSONException e) {
            throw new JsonSyntaxException("Failed to load", e);
        }
    }

    /**
     * Import a Pojav/Mojo v9+ control layout in memory.
     *
     * <p>v9 is schema-compatible with Zero's v8, but two things differ:
     * <ul>
     *   <li>keycodes are Android {@link KeyEvent} codes, while Zero's runtime
     *       (and every v8 file) expects GLFW codes;</li>
     *   <li>the bundled Mojo layouts omit {@code displayInGame/displayInMenu},
     *       relying on their own defaults, whereas Zero's Gson defaults are
     *       {@code false} (which would hide every button).</li>
     * </ul>
     * We convert keycodes and fill in the missing visibility flags, then hand
     * the layout back as v8. The source file is left untouched on disk so a
     * layout shared with Mojo keeps working there too.
     */
    private static CustomControls convertV9Layout(JSONObject oldLayoutJson) throws JSONException {
        applyDefaultDisplayFlags(oldLayoutJson.optJSONArray("mControlDataList"));
        JSONArray drawerArray = oldLayoutJson.optJSONArray("mDrawerDataList");
        if (drawerArray != null) {
            for (int i = 0; i < drawerArray.length(); i++) {
                JSONObject drawer = drawerArray.optJSONObject(i);
                if (drawer == null) continue;
                applyDefaultDisplayFlags(drawer.optJSONObject("properties"));
                applyDefaultDisplayFlags(drawer.optJSONArray("buttonProperties"));
            }
        }
        applyDefaultDisplayFlags(oldLayoutJson.optJSONArray("mJoystickDataList"));

        CustomControls layout = Tools.GLOBAL_GSON.fromJson(oldLayoutJson.toString(), CustomControls.class);
        if (layout == null) throw new JSONException("Empty control layout");
        if (layout.mControlDataList == null) layout.mControlDataList = new ArrayList<>();
        if (layout.mDrawerDataList == null) layout.mDrawerDataList = new ArrayList<>();
        if (layout.mJoystickDataList == null) layout.mJoystickDataList = new ArrayList<>();
        // A broken/absent scale would turn every size into Infinity or 0.
        if (!(layout.scaledAt >= 10f) || layout.scaledAt > 1000f) layout.scaledAt = 100f;

        for (ControlData data : layout.mControlDataList) {
            convertAndroidKeycodes(data);
        }
        for (ControlDrawerData drawer : layout.mDrawerDataList) {
            if (drawer == null) continue;
            convertAndroidKeycodes(drawer.properties);
            if (drawer.buttonProperties != null) {
                for (ControlData subButton : drawer.buttonProperties) {
                    convertAndroidKeycodes(subButton);
                }
            }
        }
        for (ControlJoystickData joystick : layout.mJoystickDataList) {
            convertAndroidKeycodes(joystick);
        }
        layout.version = 8;
        return layout;
    }

    private static void applyDefaultDisplayFlags(JSONArray controlArray) throws JSONException {
        if (controlArray == null) return;
        for (int i = 0; i < controlArray.length(); i++) {
            applyDefaultDisplayFlags(controlArray.optJSONObject(i));
        }
    }

    private static void applyDefaultDisplayFlags(JSONObject control) throws JSONException {
        if (control == null) return;
        if (!control.has("displayInGame")) control.put("displayInGame", true);
        if (!control.has("displayInMenu")) control.put("displayInMenu", true);
    }

    private static void convertAndroidKeycodes(ControlData data) {
        if (data == null) return;
        if (data.keycodes == null) data.keycodes = new int[]{0, 0, 0, 0};
        // Never let the sanitizer meet a null formula/label: it would either
        // crash or drop the button, and a centred fallback is more useful.
        if (!Tools.isValidString(data.dynamicX)) data.dynamicX = "100";
        if (!Tools.isValidString(data.dynamicY)) data.dynamicY = "100";
        if (!Tools.isValidString(data.name)) data.name = "button";
        for (int i = 0; i < data.keycodes.length; i++) {
            if (data.keycodes[i] > 0) {
                data.keycodes[i] = androidKeycodeToGlfw(data.keycodes[i]);
            }
        }
    }

    /**
     * Android {@link KeyEvent} keycode → GLFW keycode, matching the constants
     * used by Minecraft/Pojav. Unknown Android keys become {@code GLFW_KEY_UNKNOWN}
     * (0), which Zero already treats as "no key".
     */
    private static int androidKeycodeToGlfw(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return LwjglGlfwKeycode.GLFW_KEY_A + (keyCode - KeyEvent.KEYCODE_A);
        }
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return LwjglGlfwKeycode.GLFW_KEY_0 + (keyCode - KeyEvent.KEYCODE_0);
        }
        if (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F12) {
            return LwjglGlfwKeycode.GLFW_KEY_F1 + (keyCode - KeyEvent.KEYCODE_F1);
        }
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9) {
            return LwjglGlfwKeycode.GLFW_KEY_KP_0 + (keyCode - KeyEvent.KEYCODE_NUMPAD_0);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_SPACE: return LwjglGlfwKeycode.GLFW_KEY_SPACE;
            case KeyEvent.KEYCODE_APOSTROPHE: return LwjglGlfwKeycode.GLFW_KEY_APOSTROPHE;
            case KeyEvent.KEYCODE_COMMA: return LwjglGlfwKeycode.GLFW_KEY_COMMA;
            case KeyEvent.KEYCODE_MINUS: return LwjglGlfwKeycode.GLFW_KEY_MINUS;
            case KeyEvent.KEYCODE_PERIOD: return LwjglGlfwKeycode.GLFW_KEY_PERIOD;
            case KeyEvent.KEYCODE_SLASH: return LwjglGlfwKeycode.GLFW_KEY_SLASH;
            case KeyEvent.KEYCODE_SEMICOLON: return LwjglGlfwKeycode.GLFW_KEY_SEMICOLON;
            case KeyEvent.KEYCODE_EQUALS: return LwjglGlfwKeycode.GLFW_KEY_EQUAL;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return LwjglGlfwKeycode.GLFW_KEY_LEFT_BRACKET;
            case KeyEvent.KEYCODE_BACKSLASH: return LwjglGlfwKeycode.GLFW_KEY_BACKSLASH;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return LwjglGlfwKeycode.GLFW_KEY_RIGHT_BRACKET;
            case KeyEvent.KEYCODE_GRAVE: return LwjglGlfwKeycode.GLFW_KEY_GRAVE_ACCENT;
            case KeyEvent.KEYCODE_ESCAPE: return LwjglGlfwKeycode.GLFW_KEY_ESCAPE;
            case KeyEvent.KEYCODE_ENTER: return LwjglGlfwKeycode.GLFW_KEY_ENTER;
            case KeyEvent.KEYCODE_TAB: return LwjglGlfwKeycode.GLFW_KEY_TAB;
            case KeyEvent.KEYCODE_DEL: return LwjglGlfwKeycode.GLFW_KEY_BACKSPACE;
            case KeyEvent.KEYCODE_INSERT: return LwjglGlfwKeycode.GLFW_KEY_INSERT;
            case KeyEvent.KEYCODE_FORWARD_DEL: return LwjglGlfwKeycode.GLFW_KEY_DELETE;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return LwjglGlfwKeycode.GLFW_KEY_RIGHT;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LwjglGlfwKeycode.GLFW_KEY_LEFT;
            case KeyEvent.KEYCODE_DPAD_UP: return LwjglGlfwKeycode.GLFW_KEY_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return LwjglGlfwKeycode.GLFW_KEY_DOWN;
            case KeyEvent.KEYCODE_PAGE_UP: return LwjglGlfwKeycode.GLFW_KEY_PAGE_UP;
            case KeyEvent.KEYCODE_PAGE_DOWN: return LwjglGlfwKeycode.GLFW_KEY_PAGE_DOWN;
            case KeyEvent.KEYCODE_MOVE_HOME: return LwjglGlfwKeycode.GLFW_KEY_HOME;
            case KeyEvent.KEYCODE_MOVE_END: return LwjglGlfwKeycode.GLFW_KEY_END;
            case KeyEvent.KEYCODE_CAPS_LOCK: return LwjglGlfwKeycode.GLFW_KEY_CAPS_LOCK;
            case KeyEvent.KEYCODE_SCROLL_LOCK: return LwjglGlfwKeycode.GLFW_KEY_SCROLL_LOCK;
            case KeyEvent.KEYCODE_NUM_LOCK: return LwjglGlfwKeycode.GLFW_KEY_NUM_LOCK;
            case KeyEvent.KEYCODE_SYSRQ: return LwjglGlfwKeycode.GLFW_KEY_PRINT_SCREEN;
            case KeyEvent.KEYCODE_BREAK: return LwjglGlfwKeycode.GLFW_KEY_PAUSE;
            case KeyEvent.KEYCODE_NUMPAD_DOT: return LwjglGlfwKeycode.GLFW_KEY_KP_DECIMAL;
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE: return LwjglGlfwKeycode.GLFW_KEY_KP_DIVIDE;
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT: return LwjglGlfwKeycode.GLFW_KEY_KP_SUBTRACT;
            case KeyEvent.KEYCODE_NUMPAD_ADD: return LwjglGlfwKeycode.GLFW_KEY_KP_ADD;
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return LwjglGlfwKeycode.GLFW_KEY_KP_ENTER;
            case KeyEvent.KEYCODE_NUMPAD_EQUALS: return LwjglGlfwKeycode.GLFW_KEY_KP_EQUAL;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT;
            case KeyEvent.KEYCODE_CTRL_LEFT: return LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL;
            case KeyEvent.KEYCODE_ALT_LEFT: return LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return LwjglGlfwKeycode.GLFW_KEY_RIGHT_SHIFT;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return LwjglGlfwKeycode.GLFW_KEY_RIGHT_CONTROL;
            case KeyEvent.KEYCODE_ALT_RIGHT: return LwjglGlfwKeycode.GLFW_KEY_RIGHT_ALT;
            case KeyEvent.KEYCODE_META_LEFT: return LwjglGlfwKeycode.GLFW_KEY_LEFT_SUPER;
            case KeyEvent.KEYCODE_META_RIGHT: return LwjglGlfwKeycode.GLFW_KEY_RIGHT_SUPER;
            case KeyEvent.KEYCODE_MENU: return LwjglGlfwKeycode.GLFW_KEY_MENU;
            default: return LwjglGlfwKeycode.GLFW_KEY_UNKNOWN;
        }
    }


    /**
     * Normalize the layout to v8 from v6/7. An issue from the joystick height and position has to be fixed.
     * @param oldLayoutJson The old layout
     * @return The new layout with the fixed joystick height
     */
    public static CustomControls convertV6_7Layout(JSONObject oldLayoutJson) {
        CustomControls layout = Tools.GLOBAL_GSON.fromJson(oldLayoutJson.toString(), CustomControls.class);
        for (ControlJoystickData data : layout.mJoystickDataList) {
            if (data.getHeight() > data.getWidth()) {
                // Make the size square, adjust the dynamic position related to height
                float ratio = data.getHeight() / data.getWidth();

                data.dynamicX = data.dynamicX.replace("${height}", "(" + ratio + " * ${height})");
                data.dynamicY = data.dynamicY.replace("${height}", "(" + ratio + " * ${height})") +  " + (" + (ratio-1) + " * ${height})";

                data.setHeight(data.getWidth());
            }
        }
        layout.version = 8;
        return layout;
    }

    /**
     * Normalize the layout to v6 from v3/4: The stroke width is no longer dependant on the button size
     */
    private static CustomControls convertV3_4Layout(JSONObject oldLayoutJson) {
        CustomControls layout = Tools.GLOBAL_GSON.fromJson(oldLayoutJson.toString(), CustomControls.class);
        convertStrokeWidth(layout);
        layout.version = 6;
        return layout;
    }


    private static CustomControls convertV2Layout(JSONObject oldLayoutJson) throws JSONException {
        CustomControls layout = Tools.GLOBAL_GSON.fromJson(oldLayoutJson.toString(), CustomControls.class);
        JSONArray layoutMainArray = oldLayoutJson.getJSONArray("mControlDataList");
        layout.mControlDataList = new ArrayList<>(layoutMainArray.length());
        for (int i = 0; i < layoutMainArray.length(); i++) {
            JSONObject button = layoutMainArray.getJSONObject(i);
            ControlData n_button = Tools.GLOBAL_GSON.fromJson(button.toString(), ControlData.class);
            if (!Tools.isValidString(n_button.dynamicX) && button.has("x")) {
                double buttonC = button.getDouble("x");
                double ratio = buttonC / CallbackBridge.physicalWidth;
                n_button.dynamicX = ratio + " * ${screen_width}";
            }
            if (!Tools.isValidString(n_button.dynamicY) && button.has("y")) {
                double buttonC = button.getDouble("y");
                double ratio = buttonC / CallbackBridge.physicalHeight;
                n_button.dynamicY = ratio + " * ${screen_height}";
            }
            layout.mControlDataList.add(n_button);
        }
        JSONArray layoutDrawerArray = oldLayoutJson.getJSONArray("mDrawerDataList");
        layout.mDrawerDataList = new ArrayList<>();
        for (int i = 0; i < layoutDrawerArray.length(); i++) {
            JSONObject button = layoutDrawerArray.getJSONObject(i);
            JSONObject buttonProperties = button.getJSONObject("properties");
            ControlDrawerData n_button = Tools.GLOBAL_GSON.fromJson(button.toString(), ControlDrawerData.class);
            if (!Tools.isValidString(n_button.properties.dynamicX) && buttonProperties.has("x")) {
                double buttonC = buttonProperties.getDouble("x");
                double ratio = buttonC / CallbackBridge.physicalWidth;
                n_button.properties.dynamicX = ratio + " * ${screen_width}";
            }
            if (!Tools.isValidString(n_button.properties.dynamicY) && buttonProperties.has("y")) {
                double buttonC = buttonProperties.getDouble("y");
                double ratio = buttonC / CallbackBridge.physicalHeight;
                n_button.properties.dynamicY = ratio + " * ${screen_height}";
            }
            layout.mDrawerDataList.add(n_button);
        }
        convertStrokeWidth(layout);

        layout.version = 3;
        return layout;
    }

    private static CustomControls convertV1Layout(JSONObject oldLayoutJson) throws JSONException {
        CustomControls empty = new CustomControls();
        JSONArray layoutMainArray = oldLayoutJson.getJSONArray("mControlDataList");
        for (int i = 0; i < layoutMainArray.length(); i++) {
            JSONObject button = layoutMainArray.getJSONObject(i);
            ControlData n_button = new ControlData();
            int[] keycodes = new int[]{LwjglGlfwKeycode.GLFW_KEY_UNKNOWN,
                    LwjglGlfwKeycode.GLFW_KEY_UNKNOWN,
                    LwjglGlfwKeycode.GLFW_KEY_UNKNOWN,
                    LwjglGlfwKeycode.GLFW_KEY_UNKNOWN};
            n_button.dynamicX = button.getString("dynamicX");
            n_button.dynamicY = button.getString("dynamicY");
            if (!Tools.isValidString(n_button.dynamicX) && button.has("x")) {
                double buttonC = button.getDouble("x");
                double ratio = buttonC / CallbackBridge.physicalWidth;
                n_button.dynamicX = ratio + " * ${screen_width}";
            }
            if (!Tools.isValidString(n_button.dynamicY) && button.has("y")) {
                double buttonC = button.getDouble("y");
                double ratio = buttonC / CallbackBridge.physicalHeight;
                n_button.dynamicY = ratio + " * ${screen_height}";
            }
            n_button.name = button.getString("name");
            n_button.opacity = ((float) ((button.getInt("transparency") - 100) * -1)) / 100f;
            n_button.passThruEnabled = button.getBoolean("passThruEnabled");
            n_button.isToggle = button.getBoolean("isToggle");
            n_button.setHeight(button.getInt("height"));
            n_button.setWidth(button.getInt("width"));
            n_button.bgColor = 0x4d000000;
            n_button.strokeWidth = 0;
            if (button.getBoolean("isRound")) {
                n_button.cornerRadius = 35f;
            }
            int next_idx = 0;
            if (button.getBoolean("holdShift")) {
                keycodes[next_idx] = LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT;
                next_idx++;
            }
            if (button.getBoolean("holdCtrl")) {
                keycodes[next_idx] = LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL;
                next_idx++;
            }
            if (button.getBoolean("holdAlt")) {
                keycodes[next_idx] = LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT;
                next_idx++;
            }
            keycodes[next_idx] = button.getInt("keycode");
            n_button.keycodes = keycodes;
            empty.mControlDataList.add(n_button);
        }
        empty.scaledAt = (float) oldLayoutJson.getDouble("scaledAt");
        empty.version = 3;
        return empty;
    }


    /**
     * Convert the layout stroke width to the V5 form
     */
    private static void convertStrokeWidth(CustomControls layout) {
        for (ControlData data : layout.mControlDataList) {
            data.strokeWidth = Tools.pxToDp(computeStrokeWidth(data.strokeWidth, data.getWidth(), data.getHeight()));
        }

        for (ControlDrawerData data : layout.mDrawerDataList) {
            data.properties.strokeWidth = Tools.pxToDp(computeStrokeWidth(data.properties.strokeWidth, data.properties.getWidth(), data.properties.getHeight()));
            for (ControlData subButtonData : data.buttonProperties) {
                subButtonData.strokeWidth = Tools.pxToDp(computeStrokeWidth(subButtonData.strokeWidth, data.properties.getWidth(), data.properties.getWidth()));
            }
        }
    }

    /**
     * Convert a size percentage into a px size, used by older layout versions
     */
    static int computeStrokeWidth(float widthInPercent, float width, float height) {
        float maxSize = Math.max(width, height);
        return (int) ((maxSize / 2) * (widthInPercent / 100));
    }
}
