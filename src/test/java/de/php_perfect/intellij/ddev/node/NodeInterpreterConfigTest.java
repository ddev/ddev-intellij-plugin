package de.php_perfect.intellij.ddev.node;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class NodeInterpreterConfigTest {
    private final NodeInterpreterConfig config = new NodeInterpreterConfig("acol", "node");

    @Test
    void equalConfigsMatch() {
        final NodeInterpreterConfig other = new NodeInterpreterConfig("acol", "node");

        Assertions.assertEquals(this.config, this.config);
        Assertions.assertEquals(this.config, other);
        Assertions.assertEquals(this.config.hashCode(), other.hashCode());
    }

    @Test
    void differingConfigsDoNotMatch() {
        Assertions.assertNotEquals(null, this.config);
        Assertions.assertNotEquals(new Object(), this.config);
        Assertions.assertNotEquals(new NodeInterpreterConfig("other", "node"), this.config);
        Assertions.assertNotEquals(new NodeInterpreterConfig("acol", "nodejs"), this.config);
    }

    @Test
    void toStringListsFields() {
        Assertions.assertEquals("NodeInterpreterConfig{name='acol', binaryPath='node'}", this.config.toString());
    }
}
