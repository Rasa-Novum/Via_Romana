package net.rasanovum.cartography.util;

import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/** Render spans measure CPU submission time only. */
@Name("cartography.Operation")
@Label("Cartography operation")
@Category("Cartography")
@StackTrace(false)
public final class PerformanceEvent extends Event implements AutoCloseable {
    @Label("Operation")
    public String operation;

    private PerformanceEvent(String operation) {
        this.operation = operation;
        begin();
    }

    public static PerformanceEvent start(String operation) {
        return new PerformanceEvent(operation);
    }

    @Override
    public void close() {
        end();
        commit();
    }
}
