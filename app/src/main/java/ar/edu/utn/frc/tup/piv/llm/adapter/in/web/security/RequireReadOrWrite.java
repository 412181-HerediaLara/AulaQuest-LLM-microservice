package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a read endpoint of a global AI admin group: it accepts the group's read permission or
 * its write permission (a writer implies a reader). Writes keep a plain
 * {@code @RequirePermission} on the write code. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface RequireReadOrWrite {
  /** @return the admin group whose read or write permission is accepted */
  AdminGroup value();
}
