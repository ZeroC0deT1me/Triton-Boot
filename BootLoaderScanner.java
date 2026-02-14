package echelon.boot;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import echelon.util.DirectoryConfig;

/**
 * A scanner that only loads classes in the "triton" package annotated with @BootLoader.
 */
public class BootLoaderScanner {

    /**
     * Scans the entire classpath for classes in the "echelon" namespace (soon triton)
     * annotated with @BootLoader, then sorts them by priority.
     */
	public static List<Class<?>> scanAll() {
	    List<Class<?>> classes = new ArrayList<>();

	    // Existing: walk current classpath (dirs + jars)
	    String classpath = System.getProperty("java.class.path");
	    String[] paths = classpath.split(File.pathSeparator);
	    for (String path : paths) {
	        File file = new File(path);
	        if (!file.exists()) continue;

	        if (file.isDirectory()) {
	            classes.addAll(findClassesInDirectory(file, ""));
	        } else if (file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
	            classes.addAll(findClassesInJar(file));
	        }
	    }

	    // Since Echo Edition: also scan <main>/boot_script (exploded classes or jars)
	    try {
	        Path bootDir = DirectoryConfig.loadOrCreate().autoLoadByKey("boot_script", true);
	        classes.addAll(findClassesInBootScript(bootDir));
	    } catch (Throwable t) {
	        System.err.println("BootLoaderScanner: boot_script scan failed: " + t);
	    }

	    // Keep only those annotated with @BootLoader
	    List<Class<?>> annotated = new ArrayList<>();
	    for (Class<?> cls : classes) {
	        try {
	            if (cls.isAnnotationPresent(BootLoader.class)) {
	                annotated.add(cls);
	            }
	        } catch (Throwable t) {
	            System.err.println("Annotation check failed for " + cls.getName() + ": " + t.getMessage());
	        }
	    }

	    // Sort by descending priority, then by class name
	    Collections.sort(annotated, new Comparator<Class<?>>() {
	        @Override
	        public int compare(Class<?> c1, Class<?> c2) {
	            int p1 = c1.getAnnotation(BootLoader.class).priority();
	            int p2 = c2.getAnnotation(BootLoader.class).priority();
	            if (p1 != p2) return Integer.compare(p2, p1);
	            return c1.getSimpleName().compareTo(c2.getSimpleName());
	        }
	    });

	    // Optional: warn on duplicate priorities (kept as existed)
	    Map<Integer, List<String>> priorityGroups = new HashMap<>();
	    for (Class<?> cls : annotated) {
	        int prio = cls.getAnnotation(BootLoader.class).priority();
	        priorityGroups.computeIfAbsent(prio, k -> new ArrayList<>()).add(cls.getSimpleName());
	    }
	    for (Map.Entry<Integer, List<String>> e : priorityGroups.entrySet()) {
	        if (e.getValue().size() > 1) {
	            Collections.sort(e.getValue());
	            System.out.println("Warning: Multiple BootLoader classes with priority "
	                + e.getKey() + ": " + e.getValue());
	        }
	    }

	    return annotated;
	}


    private static List<Class<?>> findClassesInDirectory(File directory, String packageName) {
        List<Class<?>> classes = new ArrayList<>();
        File[] files = directory.listFiles();
        if (files == null) return classes;

        for (File file : files) {
            if (file.isDirectory()) {
                String newPkg = packageName.isEmpty()
                    ? file.getName()
                    : packageName + "." + file.getName();
                // Only dive into "echelon" packages
                
                //Skip echelon key check for now
                /*if (!newPkg.startsWith("echelon")) {
                    continue;
                }*/
                
                classes.addAll(findClassesInDirectory(file, newPkg));
            } else if (file.getName().endsWith(".class")) {
                String clsName = file.getName().substring(0, file.getName().length() - 6);
                String fullName = packageName.isEmpty()
                    ? clsName
                    : packageName + "." + clsName;
                // Skip anything not in the namespace
                if (!fullName.startsWith("echelon.")) {
                    continue;
                }
                try {
                    classes.add(Class.forName(fullName, false,
                        Thread.currentThread().getContextClassLoader()));
                } catch (Throwable t) {
                    // quietly skip linkage errors or missing deps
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
                JarEntry entry = ents.nextElement();
                String name = entry.getName();
                // Only consider .class under echelon/
                if (!name.startsWith("echelon/") || !name.endsWith(".class")) {
                    continue;
                }
                String fullName = name
                    .replace('/', '.')
                    .substring(0, name.length() - 6);
                try {
                    classes.add(Class.forName(fullName, false,
                        Thread.currentThread().getContextClassLoader()));
                } catch (Throwable t) {
                    // skip any errors
                }
            }
        } catch (IOException ignore) { }
        return classes;
    }
    
 // Scans <main>/boot_script for both exploded classes and .jar files.
 // Loads via a temporary URLClassLoader so classes not on the app classpath can still be found.
 private static List<Class<?>> findClassesInBootScript(Path bootDir) {
     List<Class<?>> out = new ArrayList<>();
     if (bootDir == null || !Files.isDirectory(bootDir)) return out;

     try {
         List<URL> urls = new ArrayList<>();
         urls.add(bootDir.toUri().toURL());

         // Add jars in boot_script and boot_script/lib (1 level deep)
         try (DirectoryStream<Path> ds = Files.newDirectoryStream(bootDir, "*.jar")) {
             for (Path jar : ds) urls.add(jar.toUri().toURL());
         } catch (IOException ignored) { }

         Path lib = bootDir.resolve("lib");
         if (Files.isDirectory(lib)) {
             try (DirectoryStream<Path> ds = Files.newDirectoryStream(lib, "*.jar")) {
                 for (Path jar : ds) urls.add(jar.toUri().toURL());
             } catch (IOException ignored) { }
         }

         try (URLClassLoader ucl = new URLClassLoader(urls.toArray(new URL[0]),
                 Thread.currentThread().getContextClassLoader())) {

             // Exploded .class files
             try {
                 Files.walk(bootDir).forEach(p -> {
                     if (!p.toString().endsWith(".class")) return;
                     String rel = bootDir.relativize(p).toString().replace(File.separatorChar, '.');
                     if (rel.endsWith(".class")) rel = rel.substring(0, rel.length() - 6);
                     // Keep same namespace rule as your scanner
                     if (!rel.startsWith("echelon.")) return;
                     try {
                         out.add(Class.forName(rel, false, ucl));
                     } catch (Throwable ignore) { }
                 });
             } catch (IOException ignored) { }

             // Jars found above
             for (URL u : urls) {
                 File f = new File(u.toURI());
                 if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                 try (JarFile jar = new JarFile(f)) {
                     Enumeration<JarEntry> e = jar.entries();
                     while (e.hasMoreElements()) {
                         JarEntry je = e.nextElement();
                         String name = je.getName();
                         if (!name.endsWith(".class") || !name.startsWith("echelon/")) continue;
                         String cn = name.replace('/', '.').substring(0, name.length() - 6);
                         try {
                             out.add(Class.forName(cn, false, ucl));
                         } catch (Throwable ignore) { }
                     }
                 } catch (Throwable ignore) { }
             }
         }
     } catch (Throwable t) {
         System.err.println("BootLoaderScanner.findClassesInBootScript: " + t);
     }
     return out;
 }

}
