package net.kdt.pojavlaunch.fragments;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.customcontrols.gamepad.Gamepad;
import net.kdt.pojavlaunch.customcontrols.gamepad.GamepadMapperAdapter;

import fr.spse.gamepad_remapper.RemapperManager;
import fr.spse.gamepad_remapper.RemapperView;

public class GamepadMapperFragment extends Fragment implements
        View.OnKeyListener, View.OnGenericMotionListener, AdapterView.OnItemSelectedListener {
    public static final String TAG = "GamepadMapperFragment";
    private final RemapperView.Builder mRemapperViewBuilder = new RemapperView.Builder(null)
            .remapA(true)
            .remapB(true)
            .remapX(true)
            .remapY(true)
            .remapLeftJoystick(true)
            .remapRightJoystick(true)
            .remapStart(true)
            .remapSelect(true)
            .remapLeftShoulder(true)
            .remapRightShoulder(true)
            .remapLeftTrigger(true)
            .remapRightTrigger(true)
            .remapDpad(true);
    private final Handler mExitHandler = new Handler(Looper.getMainLooper());
    private final Runnable mExitRunnable = () -> {
        Activity activity = getActivity();
        if(activity == null) return;
        activity.onBackPressed();
    };
    private RemapperManager mInputManager;
    private GamepadMapperAdapter mMapperAdapter;
    private Gamepad mGamepad;
    private TextView mConnectedSummary;
    private View mListeningRing;
    private ObjectAnimator mListeningPulse;
    private InputManager mSystemInputManager;
    private final InputManager.InputDeviceListener mDeviceListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int deviceId) { updateConnectedControllers(null); }
        @Override public void onInputDeviceRemoved(int deviceId) { updateConnectedControllers(null); }
        @Override public void onInputDeviceChanged(int deviceId) { updateConnectedControllers(null); }
    };
    public GamepadMapperFragment() {
        super(R.layout.fragment_controller_remapper);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mConnectedSummary = view.findViewById(R.id.gamepad_connected_summary);
        mListeningRing = view.findViewById(R.id.gamepad_listening_ring);
        startListeningPulse();
        mSystemInputManager = (InputManager) view.getContext().getSystemService(Context.INPUT_SERVICE);
        if (mSystemInputManager != null) {
            mSystemInputManager.registerInputDeviceListener(mDeviceListener, mExitHandler);
        }
        updateConnectedControllers(null);

        RecyclerView buttonRecyclerView = view.findViewById(R.id.gamepad_remapper_recycler);
        mMapperAdapter = new GamepadMapperAdapter(view.getContext());
        buttonRecyclerView.setLayoutManager(new LinearLayoutManager(view.getContext()));
        buttonRecyclerView.setAdapter(mMapperAdapter);
        buttonRecyclerView.setOnKeyListener(this);
        buttonRecyclerView.setOnGenericMotionListener(this);
        buttonRecyclerView.requestFocus();
        mInputManager = new RemapperManager(view.getContext(), mRemapperViewBuilder);
        Spinner grabStateSpinner = view.findViewById(R.id.gamepad_remapper_mode_spinner);
        ArrayAdapter<String> mGrabStateAdapter = new ArrayAdapter<>(view.getContext(), R.layout.support_simple_spinner_dropdown_item);
        mGrabStateAdapter.addAll(getString(R.string.customctrl_visibility_in_menus), getString(R.string.customctrl_visibility_ingame));
        grabStateSpinner.setAdapter(mGrabStateAdapter);
        grabStateSpinner.setSelection(0);
        grabStateSpinner.setOnItemSelectedListener(this);
    }

    private void startListeningPulse() {
        if (mListeningRing == null) return;
        if (mListeningPulse != null) mListeningPulse.cancel();
        mListeningPulse = ObjectAnimator.ofPropertyValuesHolder(
                mListeningRing,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.45f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.45f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.9f, 0.15f)
        );
        mListeningPulse.setDuration(1100L);
        mListeningPulse.setRepeatCount(ValueAnimator.INFINITE);
        mListeningPulse.setRepeatMode(ValueAnimator.RESTART);
        mListeningPulse.start();
    }

    private void updateConnectedControllers(@Nullable InputDevice activeDevice) {
        if (mConnectedSummary == null) return;
        StringBuilder names = new StringBuilder();
        int count = 0;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice dev = InputDevice.getDevice(id);
            if (dev == null || dev.isVirtual()) continue;
            int src = dev.getSources();
            boolean isGamepad = (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
            if (!isGamepad) continue;
            if (count > 0) names.append(" • ");
            names.append(dev.getName());
            count++;
        }
        if (count > 0) {
            mConnectedSummary.setText(count + " connected: " + names + " — press any button to map");
        } else if (activeDevice != null) {
            mConnectedSummary.setText("Active: " + activeDevice.getName() + " — press any button to map");
        } else {
            mConnectedSummary.setText("Listening for controller input — press any button");
        }
    }

    @Override
    public void onDestroyView() {
        if (mListeningPulse != null) {
            mListeningPulse.cancel();
            mListeningPulse = null;
        }
        if (mSystemInputManager != null) {
            mSystemInputManager.unregisterInputDeviceListener(mDeviceListener);
            mSystemInputManager = null;
        }
        mListeningRing = null;
        mConnectedSummary = null;
        super.onDestroyView();
    }

    private void createGamepad(View mainView, InputDevice inputDevice) {
        mGamepad = new Gamepad(mainView, inputDevice, mMapperAdapter, false) {
            @Override
            public void handleGamepadInput(int keycode, float value) {
                if(keycode == KeyEvent.KEYCODE_BUTTON_SELECT) {
                    handleExitButton(value > 0.5);
                }
                super.handleGamepadInput(keycode, value);
            }
        };
    }

    private void handleExitButton(boolean isPressed) {
        if(isPressed) mExitHandler.postDelayed(mExitRunnable, 400);
        else mExitHandler.removeCallbacks(mExitRunnable);
    }

    @Override
    public boolean onKey(View view, int i, KeyEvent keyEvent) {
        View mainView = getView();
        if(!Gamepad.isGamepadEvent(keyEvent) || mainView == null) return false;
        if(mGamepad == null) {
            createGamepad(mainView, keyEvent.getDevice());
            updateConnectedControllers(keyEvent.getDevice());
        }
        mInputManager.handleKeyEventInput(mainView.getContext(), keyEvent, mGamepad);
        return true;
    }

    @Override
    public boolean onGenericMotion(View view, MotionEvent motionEvent) {
        View mainView = getView();
        if(!Gamepad.isGamepadEvent(motionEvent) || mainView == null) return false;
        if(mGamepad == null) {
            createGamepad(mainView, motionEvent.getDevice());
            updateConnectedControllers(motionEvent.getDevice());
        }
        mInputManager.handleMotionEventInput(mainView.getContext(), motionEvent, mGamepad);
        return true;
    }

    @Override
    public void onItemSelected(AdapterView<?> adapterView, View view, int i, long l) {
        boolean grab = i == 1;
        mMapperAdapter.setGrabState(grab);
    }

    @Override
    public void onNothingSelected(AdapterView<?> adapterView) {

    }
}
