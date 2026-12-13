package io.github.mki98.dbeaver.ords;

import org.jkiss.dbeaver.DBException;

/** Signals a stale edit so the dialog can offer an explicit reload choice. */
final class OrdsConflictException extends DBException {
    OrdsConflictException(String message) { super(message); }
}
