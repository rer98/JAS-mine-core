/*
 * (C) Copyright 2026, by Ross Richardson
 * Checks initial and runtime saves in the desktop parameter editor.
 * @author ross richardson
 */
package microsim.gui.shell.parameter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.metawidget.swing.SwingMetawidget;

import microsim.annotation.GUIparameter;
import microsim.annotation.ModelParameter;

public class ParameterFrameRuntimeTest {
    @GUIparameter(runtimeModifiable = false)
    private Integer popSize = 100;
    @GUIparameter(runtimeModifiable = false)
    private Boolean fixRandomSeed = true;
    @GUIparameter(runtimeModifiable = false)
    private Long seed = 606L;
    @GUIparameter
    private String label = "before";
    @SuppressWarnings("removal")
    @ModelParameter
    private String legacy = "before";
    private int populationWrites;

    public Integer getPopSize() { return popSize; }
    public void setPopSize(Integer value) {
        popSize = value;
        populationWrites++;
    }
    public Boolean getFixRandomSeed() { return fixRandomSeed; }
    public void setFixRandomSeed(Boolean value) { fixRandomSeed = value; }
    public Long getSeed() { return seed; }
    public void setSeed(Long value) { seed = value; }
    public String getLabel() { return label; }
    public void setLabel(String value) { label = value; }
    public String getLegacy() { return legacy; }
    public void setLegacy(String value) { legacy = value; }

    private static SwingMetawidget editor(ParameterFrame frame) {
        JScrollPane scroll = (JScrollPane) frame.getContentPane().getComponent(0);
        return (SwingMetawidget) scroll.getViewport().getView();
    }

    @Test
    void initialSaveAcceptsEditsAndRuntimeSaveSkipsFixedFields() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ParameterFrame frame = new ParameterFrame(this);
            try {
                SwingMetawidget editor = editor(frame);
                assertTrue(editor.getComponent("popSize").isEnabled());
                editor.setValue("250", "popSize");
                editor.setValue(false, "fixRandomSeed");
                editor.setValue("888", "seed");
                frame.save();
                assertEquals(250, popSize);
                assertFalse(fixRandomSeed);
                assertEquals(888L, seed);
                frame.lockFixedParameters();
                assertFalse(editor.getComponent("popSize").isEnabled());
                assertFalse(editor.getComponent("fixRandomSeed").isEnabled());
                assertFalse(editor.getComponent("seed").isEnabled());
                assertTrue(editor.getComponent("label").isEnabled());
                assertTrue(editor.getComponent("legacy").isEnabled());

                // Even if a control is re-enabled, Update must never call its setter.
                editor.getComponent("popSize").setEnabled(true);
                editor.setValue("999", "popSize");
                editor.setValue(true, "fixRandomSeed");
                editor.setValue("123", "seed");
                editor.setValue("after", "label");
                editor.setValue("after", "legacy");
                frame.save();
                assertEquals(1, populationWrites);
                assertEquals(250, popSize);
                assertFalse(fixRandomSeed);
                assertEquals(888L, seed);
                assertEquals("after", label);
                assertEquals("after", legacy);
            } finally {
                frame.dispose();
            }
        });
    }

    @Test
    void newFrameAcceptsInitialValuesAgain() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ParameterFrame previous = new ParameterFrame(this);
            previous.lockFixedParameters();
            previous.dispose();
            ParameterFrame next = new ParameterFrame(this);
            try {
                assertTrue(editor(next).getComponent("popSize").isEnabled());
                editor(next).setValue("300", "popSize");
                next.save();
                assertEquals(300, popSize);
            } finally {
                next.dispose();
            }
        });
    }
}
