// Delete.f — Saleh Khaled Saleh Alzhrani (github.com/1324Sa)
package com.saleh1324.deletef;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(StoragePlugin.class);
        super.onCreate(savedInstanceState);
    }
}
