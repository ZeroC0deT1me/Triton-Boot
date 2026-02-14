package echelon.boot;

public interface ExtraBootObserver {
    default void onPhaseStart(String phaseName, int totalClasses) {}
    default void onClassStart(Class<?> cls, int priority) {}

    // Tell the UI how many steps this class reports (for [n/max] badge)
    default void onClassPlannedTasks(Class<?> cls, int totalSteps) {}

    // Numeric progress updates (n of max)
    default void onClassProgress(Class<?> cls, int done, int total) {}

    // Additional, only for real textual milestones
    default void onClassStep(Class<?> cls, String stepLabel) {}

    default void onClassComplete(Class<?> cls) {}
    default void onError(Class<?> cls, Throwable t) {}
    default void onPhaseComplete() {}
}
