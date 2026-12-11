package com.audiomixer.app;

// Runs in a process started by Shizuku with shell (ADB) rights. See VolumeUserService.
interface IVolumeService {
    // Called by Shizuku when the service is removed (fixed transaction code).
    void destroy() = 16777114;

    // Sets the volume (0..1 gain) of every audio player belonging to the app with this uid.
    void setAppVolume(int uid, float gain) = 1;

    // Short human-readable diagnostic text.
    String status() = 2;
}
