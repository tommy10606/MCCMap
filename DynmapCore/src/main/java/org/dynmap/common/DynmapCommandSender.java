// Modified for MCCMap: Paper-only support and a read-only website (2026).
package org.dynmap.common;

public interface DynmapCommandSender {
    /** Stable identity across command wrappers for the same sender. */
    default Object confirmationIdentity() { return this; }

    /**
     * Does command sender have given security privilege
     * @param privid - privilege ID
     * @return true if it does, false if it doesn't
     */
    public boolean hasPrivilege(String privid);
    /**
     * Send given message to command sender
     * @param msg - message to be sent (with color codes marked &amp;0 to &amp;F)
     */
    public void sendMessage(String msg);
    /**
     * Test if command sender is still connected/online
     * @return true if connected, false if not
     */
    public boolean isConnected();
    /**
     * Is operator privilege
     * @return true if operator
     */
    public boolean isOp();
    /**
     * Test for permission node (no mccmap. prefix assumed)
     * @param node - permission ID
     * @return true if allowed
     */
    public boolean hasPermissionNode(String node);
}
