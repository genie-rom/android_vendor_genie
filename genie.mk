# Genie product config. Lineage's common.mk inherits vendor/extra/product.mk,
# which the manifest copies from vendor/genie/extra/product.mk, and that file
# inherits this one.

PRODUCT_PACKAGES += \
    agentd \
    AgentCore

# Products built on generic_system.mk (the emulator) only allow its own files
# in /system. Lineage allowlists its additions the same way in common.mk.
PRODUCT_ARTIFACT_PATH_REQUIREMENT_ALLOWED_LIST += \
    system/bin/agentd \
    system/etc/init/agentd.rc

# agentd lives in /system/bin, so its policy belongs with the platform side
# (system_ext), next to Lineage's own device/lineage/sepolicy/common/private.
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += \
    vendor/genie/sepolicy
