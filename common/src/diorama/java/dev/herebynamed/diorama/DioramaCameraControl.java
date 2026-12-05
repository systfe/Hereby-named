package dev.herebynamed.diorama;

/** Minimal camera hook implemented by MapScreenMixin to support smooth Tab panning. */
public interface DioramaCameraControl {
    double hereby$centerU();
    double hereby$centerV();
    void hereby$setCamera(double centerU, double centerV);
}
