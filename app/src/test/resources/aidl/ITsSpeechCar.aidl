package com.ts.tsspeechlib.car;

interface ITsSpeechCar {
    int getCarSpeed();
    int getCarRpm();
    int getGearPos();
    String getGearName();
    int getFuelLevel();
    int getOilTemp();
    boolean isCarOn();
    boolean isDoorOpen(int index);
    void setCarInfo(int value);
    void sendCmd(String cmd);
    byte[] getRawData();
    int getSpeed(int wheel);
}
