package echelon.boot;

import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ExtraBoot {
    Class<?> extend();
    int priority() default 1;
    int taskAmount() default 1;
    String loader() default "core";   // ← exactly one tag per class
}