package com.mahmoud.fastscanner;

/** بيحقن الـapplication context بدري — عشان SmcFlow ما يلاقيش ctx فاضي. */
public class ScanakApp extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        try { SmcFlow.get().setContext(getApplicationContext()); } catch (Throwable ignored) {}
    }
}
