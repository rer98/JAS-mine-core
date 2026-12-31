/* (C) Copyright 2026, by Ross Richardson
 *
 * Desktop history must work with a parameter window that only exposes save().
 *
 * @author ross richardson
 */
package microsim.gui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.List;
import javax.swing.SwingUtilities;

import microsim.annotation.GUIparameter;
import microsim.data.GUIParameterHistory.ParameterValue;
import microsim.engine.AbstractSimulationManager;
import microsim.gui.shell.MicrosimShell.ParameterEditor;
import microsim.gui.shell.parameter.ParameterFrame;
import org.junit.jupiter.api.Test;
import org.metawidget.swing.SwingMetawidget;

public class ParameterEditorTest extends AbstractSimulationManager {
    private int failedSnapshot;
    private int snapshots;

    @Override public void buildObjects() {}
    @Override public void buildSchedule() {}

    @Override public String getId() {
        if (++snapshots == failedSnapshot) throw new IllegalStateException("Fictional history failure");
        return super.getId();
    }

    @GUIparameter
    private String label = "original";

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    // Custom frames can group controls into different nested containers.
    private static SwingMetawidget findWidget(Container parent) {
        for (Component child : parent.getComponents()) {
            if (child instanceof SwingMetawidget widget) return widget;
            if (child instanceof Container container) {
                SwingMetawidget widget = findWidget(container);
                if (widget != null) return widget;
            }
        }
        return null;
    }

    @Test
    void recordsAnEditOnlyWhenItIsApplied() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ParameterFrame frame = new ParameterFrame(this);
            try {
                var editor = new ParameterEditor(this, frame);
                SwingMetawidget widget = findWidget(frame.getContentPane());
                assertNotNull(widget);
                assertTrue(editor.apply().isEmpty());
                widget.setValue("edited", "label");
                assertEquals("original", label);
                assertEquals(List.of(new ParameterValue(getClass().getName(), "label", "edited")),
                        editor.apply());
                assertEquals("edited", label);
                assertTrue(editor.apply().isEmpty());
            } finally {
                frame.dispose();
            }
        });
    }

    @Test
    void unreadableHistoryBeforeOrAfterAnEditDoesNotPreventSaving() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int failAt : List.of(1, 2)) {
                var target = new ParameterEditorTest();
                ParameterFrame frame = new ParameterFrame(target);
                try {
                    var editor = new ParameterEditor(target, frame);
                    findWidget(frame.getContentPane()).setValue("applied", "label");
                    target.failedSnapshot = target.snapshots + failAt;
                    assertTrue(editor.apply().isEmpty());
                    assertEquals("applied", target.label);
                } finally {
                    frame.dispose();
                }
            }
        });
    }

    @Test
    void aRealSaveFailureIsStillReported() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var failure = new IllegalArgumentException("Fictional edit failure");
            var frame = new ParameterFrame(this) {
                @Override public void save() { throw failure; }
            };
            try {
                var editor = new ParameterEditor(this, frame);
                assertSame(failure, assertThrows(IllegalArgumentException.class, editor::apply));
            } finally {
                frame.dispose();
            }
        });
    }
}
