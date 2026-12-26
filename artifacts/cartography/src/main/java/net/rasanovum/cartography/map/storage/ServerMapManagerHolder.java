package net.rasanovum.cartography.map.storage;

public interface ServerMapManagerHolder {
    ServerMapManager cartography$getMapManager();

    ServerMapManager cartography$peekMapManager();

    void cartography$clearMapManager();
}
