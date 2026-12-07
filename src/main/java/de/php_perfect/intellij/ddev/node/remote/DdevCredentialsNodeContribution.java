package de.php_perfect.intellij.ddev.node.remote;

import com.intellij.remote.CredentialsType;
import com.intellij.remote.ext.CredentialsLanguageContribution;
import com.jetbrains.nodejs.remote.NodeJSCredentialsContribution;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jetbrains.annotations.NotNull;

public final class DdevCredentialsNodeContribution
        extends CredentialsLanguageContribution<NodeJSCredentialsContribution>
        implements NodeJSCredentialsContribution<DdevCredentialsHolder> {

    @Override
    public @NotNull CredentialsType<DdevCredentialsHolder> getType() {
        return DdevCredentialsType.getInstance();
    }

    @Override
    public @NotNull Class<NodeJSCredentialsContribution> getLanguageContributionClass() {
        return NodeJSCredentialsContribution.class;
    }

    @Override
    public @NotNull NodeJSCredentialsContribution<DdevCredentialsHolder> getLanguageContribution() {
        return this;
    }
}
