package echelon.boot;

import javax.swing.SwingUtilities;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public class ExtraBootRunner {
	
	// top-level field
	private static volatile ExtraBootObserver OBSERVER;

	// public setter
	public static void setObserver(ExtraBootObserver o) { OBSERVER = o; }
	private static ExtraBootObserver obs() { return OBSERVER; }

    // ─── Loader-tags stack: always contains "core" by default ───────────────────────
    private static final Set<String> loaderTags = new LinkedHashSet<>();
    static {
        loaderTags.add("core");
    }

    /** Push another tag onto the stack (e.g. "desktop", "music", etc.). */
    public static void addLoaderTag(String tag) {
        loaderTags.add(tag);
    }

    /** (Optional) Replace the entire tag set. */
    public static void setLoaderTags(Collection<String> tags) {
        loaderTags.clear();
        loaderTags.addAll(tags);
    }

    /** Read-only view of current loader-tags. */
    public static Set<String> getLoaderTags() {
        return Collections.unmodifiableSet(loaderTags);
    }

    /**
     * Scans the classpath for classes in the "echelon" namespace
     * annotated with @ExtraBoot, then filters them by loader-tags.
     */
    public static List<Class<?>> scanExtraBootClasses() {
        List<Class<?>> classes = new ArrayList<>();
        String classpath = System.getProperty("java.class.path");
        String[] paths = classpath.split(File.pathSeparator);

        for (String path : paths) {
            File file = new File(path);
            if (!file.exists()) continue;

            if (file.isDirectory()) {
                classes.addAll(findClassesInDirectory(file, ""));
            } else if (path.toLowerCase().endsWith(".jar")) {
                classes.addAll(findClassesInJar(file));
            }
        }

        // Keep only those annotated with @ExtraBoot whose loader() tag is active
        List<Class<?>> extraBoot = new ArrayList<>();
        for (Class<?> cls : classes) {
            try {
                if (cls.isAnnotationPresent(ExtraBoot.class)) {
                    ExtraBoot ann = cls.getAnnotation(ExtraBoot.class);
                    if (loaderTags.contains(ann.loader())) {
                        extraBoot.add(cls);
                    }
                    
                }
            } catch (Throwable t) {
                System.err.println("ExtraBootRunner: failed to check @ExtraBoot on "
                    + cls.getName() + ": " + t.getMessage());
            }
        }

        return extraBoot;
    }

    /**
     * Calculates the sum of taskAmount() for all @ExtraBoot classes,
     * after sorting them by descending priority.
     */
    public static int getExtraBootTotalTaskAmount() {
        List<Class<?>> list = scanExtraBootClasses();
        Collections.sort(list, Comparator.comparingInt(
            (Class<?> c) -> c.getAnnotation(ExtraBoot.class).priority()
        ).reversed());

        int total = 0;
        for (Class<?> cls : list) {
            total += cls.getAnnotation(ExtraBoot.class).taskAmount();
        }
        return total;
    }

    public static int getExtraBootTotalClassAmount() {
        List<Class<?>> list = scanExtraBootClasses();
        Collections.sort(list, Comparator.comparingInt(
            (Class<?> c) -> c.getAnnotation(ExtraBoot.class).priority()
        ).reversed());

        // count each class as “1” instead of summing taskAmount()
        return list.size();
    }
    
    /**
     * Runs all @ExtraBoot.initialize() methods in priority order,
     * updates BootProgress and Boot.overallLabel accordingly,
     * then invokes onComplete on the EDT.
     */
    public static void runExtraBootTasks(Runnable onComplete) {
        final int startCount = BootProgress.getOverallCompleted();
        final int totalTasks = getExtraBootTotalTaskAmount();

        SwingUtilities.invokeLater(() -> BootProgress.addToOverallMax(totalTasks));

        List<Class<?>> list = scanExtraBootClasses();
        list.sort(Comparator.comparingInt(
            (Class<?> c) -> c.getAnnotation(ExtraBoot.class).priority()
        ).reversed());

        if (obs() != null) obs().onPhaseStart("ExtraBoot", list.size());

        for (Class<?> cls : list) {
            ExtraBoot ann = cls.getAnnotation(ExtraBoot.class);
            final int taskAmount = ann.taskAmount();
            final int prio       = ann.priority();
            final String name    = cls.getSimpleName();

            SwingUtilities.invokeLater(() -> {
                BootProgress.setSubMax(taskAmount);
                Boot.subTaskLabel.setText("Extra Booting: " + name + " starting…");
            });

            if (obs() != null) {
                obs().onClassStart(cls, prio);
                // Announce total planned steps so UI can show [0/max]
                obs().onClassPlannedTasks(cls, taskAmount);
            }

            try {
                // Real textual step (method trace)
                if (obs() != null) obs().onClassStep(cls, "invoking initialize()");
                cls.getMethod("initialize").invoke(null);
                BootProgress.extraBootClassCompleted();
            } catch (Throwable t) {
                System.err.println("ExtraBootRunner: failed to invoke initialize on "
                    + name + ": " + t.getMessage());
                if (obs() != null) obs().onError(cls, t);
            }

            // Numeric progress only (drive the [n/max] badge); no "Step i" text spam
            for (int i = 1; i <= taskAmount; i++) {
                final int done = i;
                if (obs() != null) obs().onClassProgress(cls, done, taskAmount);

                SwingUtilities.invokeLater(() -> {
                    BootProgress.subTaskCompleted("Processing " + name);
                    BootProgress.addOverallTask();
                    int doneSoFar = BootProgress.getOverallCompleted() - startCount;
                    Boot.overallLabel.setText(
                        "Loading Extra Boot Tasks: " + doneSoFar + " / " + totalTasks
                    );
                });
                try { Thread.sleep(50); } catch (InterruptedException ignored) {}
            }

            if (obs() != null) obs().onClassComplete(cls);
        }

        if (obs() != null) obs().onPhaseComplete();

        SwingUtilities.invokeLater(onComplete);
    }


    // ----- helper methods to only load echelon.* classes -----

    private static List<Class<?>> findClassesInDirectory(File dir, String pkg) {
        List<Class<?>> classes = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return classes;

        for (File f : files) {
            if (f.isDirectory()) {
                String nextPkg = pkg.isEmpty() ? f.getName() : pkg + "." + f.getName();
                if (nextPkg.startsWith("echelon")) {
                    classes.addAll(findClassesInDirectory(f, nextPkg));
                }
            } else if (f.getName().endsWith(".class")) {
                String clsName = f.getName().substring(0, f.getName().length() - 6);
                String fullName = pkg.isEmpty() ? clsName : pkg + "." + clsName;
                if (fullName.startsWith("echelon.")) {
                    try {
                        classes.add(Class.forName(fullName, false,
                            Thread.currentThread().getContextClassLoader()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return classes;
    }

    private static List<Class<?>> findClassesInJar(File jarFile) {
        List<Class<?>> classes = new ArrayList<>();
        try (JarFile jar = new JarFile(jarFile)) {
            Enumeration<JarEntry> ents = jar.entries();
            while (ents.hasMoreElements()) {
                JarEntry e = ents.nextElement();
                String name = e.getName();
                if (!name.startsWith("echelon/") || !name.endsWith(".class")) {
                    continue;
                }
                String fullName = name.replace('/', '.').substring(0, name.length() - 6);
                try {
                    classes.add(Class.forName(fullName, false,
                        Thread.currentThread().getContextClassLoader()));
                } catch (Throwable ignored) {
                }
            }
        } catch (IOException ignored) { }
        return classes;
    }
}
