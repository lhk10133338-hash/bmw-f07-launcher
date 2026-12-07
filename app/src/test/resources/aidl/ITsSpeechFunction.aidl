package com.ts.tsspeechlib.function;

interface ITsSpeechFunction {
    int GetSpeed();
    int GetOilLeftOver();
    int[] GetCarDoorInfo();
    int[] GetCarFrRadar();
    int[] GetCarLrRadar();
    int GetTotalKilometers();
    boolean GetLeftTurnSignal();
    boolean IsCameraMode();
    int GetMcuPowerState();
    void SetCarInfo(int value);
    void SendCmd(String cmd);
    int GetSpeedByWheel(int wheel);
}
