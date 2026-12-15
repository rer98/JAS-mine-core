package microsim.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.ElementType;

/**
 * Marks a simulation manager field for display in the parameter editor.
 * Parameters are editable by default. The desktop GUI applies initial edits
 * at Build. After a successful build, it disables controls for fields marked
 * {@code runtimeModifiable = false} and skips those fields during Update
 * Parameters. Restart allows initial values to be edited again.
 * <p>
 * Use this annotation in place of the deprecated {@link ModelParameter}.
 * Fields annotated only with {@code @ModelParameter} remain editable.
 * Other interfaces are responsible for enforcing the flag themselves.
 *
 * @author ross richardson
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.FIELD })
public @interface GUIparameter {

    public String section() default "";

    public String name() default "";

    public String description() default "";

    /**
     * @return whether the parameter may be edited after the model is built
     */
    public boolean runtimeModifiable() default true;

}
