package com.gargolayt.autotap;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(AutoTapPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
