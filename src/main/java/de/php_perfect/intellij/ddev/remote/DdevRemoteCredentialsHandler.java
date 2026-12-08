package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.remote.ext.CannotLoadCredentialsException;
import com.intellij.remote.ext.RemoteCredentialsHandler;
import org.jdom.Element;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevRemoteCredentialsHandler implements RemoteCredentialsHandler {
    private static final String PROJECT_NAME_ATTR = "DDEV_PROJECT_NAME";
    private static final String SERVICE_NAME_ATTR = "DDEV_SERVICE_NAME";

    private final @NotNull DdevCredentialsHolder credentials;

    public DdevRemoteCredentialsHandler(@NotNull DdevCredentialsHolder credentials) {
        this.credentials = credentials;
    }

    @Override
    public @NotNull String getId() {
        final String projectName = this.credentials.getProjectName();
        final String serviceName = this.credentials.getServiceName();
        if (DdevCredentialsHolder.DEFAULT_SERVICE.equals(serviceName)) {
            return DdevCredentialsType.DDEV_PREFIX + "ddev/" + projectName + "/";
        }
        return DdevCredentialsType.DDEV_PREFIX + "ddev/" + projectName + "/" + serviceName + "/";
    }

    @Override
    public void save(@NotNull Element rootElement) {
        rootElement.setAttribute(PROJECT_NAME_ATTR, this.credentials.getProjectName());
        rootElement.setAttribute(SERVICE_NAME_ATTR, this.credentials.getServiceName());
    }

    @Override
    public @NotNull String getPresentableDetails(@NotNull String interpreterPath) {
        final String projectName = this.credentials.getProjectName();
        if (StringUtil.isEmpty(projectName)) {
            return "DDEV (" + interpreterPath + ")";
        }
        return "DDEV " + projectName + " (" + interpreterPath + ")";
    }

    @Override
    public void load(@Nullable Element rootElement) throws CannotLoadCredentialsException {
        if (rootElement == null) {
            throw new CannotLoadCredentialsException("Cannot load DDEV credentials from null element");
        }

        final String projectName = rootElement.getAttributeValue(PROJECT_NAME_ATTR);
        if (projectName == null) {
            throw new CannotLoadCredentialsException("Missing " + PROJECT_NAME_ATTR + " attribute in DDEV credentials");
        }

        final String serviceName = rootElement.getAttributeValue(SERVICE_NAME_ATTR);
        this.credentials.setProjectName(projectName);
        this.credentials.setServiceName(StringUtil.isEmpty(serviceName) ? DdevCredentialsHolder.DEFAULT_SERVICE : serviceName);
    }
}
