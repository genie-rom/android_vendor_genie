# SPDX-FileCopyrightText: The Genie Project
# SPDX-License-Identifier: Apache-2.0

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

# Navigation (gestures or buttons) is not removed at build time: hand mode needs
# it. In agent mode AgentCore hides it at runtime (dev.agent.core.mode.Mode).

# Boot animation. Lineage's bootanimation.zip module ships this file instead of
# generating its own when TARGET_BOOTANIMATION is set (no patch needed); the dark
# variant is a symlink to it. Regenerate with vendor/genie/bootanimation/generate.sh.
TARGET_BOOTANIMATION := vendor/genie/bootanimation/bootanimation.zip

# Per-machine developer settings, never committed (see .gitignore). For example
# PRODUCT_ADB_KEYS := vendor/genie/local/adb_keys, so a dev phone's recovery and
# system trust this computer's adb key even right after Format data.
-include vendor/genie/local.mk

# Google apps (Play Store, Play services, Google's setup wizard) from
# vendor/gapps, MindTheGapps synced by manifest/snippets/genie.xml. On by
# default for arm64. To leave them out, set WITH_GMS := false in local.mk or
# pass WITH_GMS=false on the build command line. This block comes after
# local.mk so that setting counts. If vendor/gapps was not synced (repo group
# "gapps" skipped), the build carries on without them.
# Board variables such as TARGET_ARCH are not set yet while product makefiles
# run, so the arch comes from the product name: the emulator products end in
# _x86_64, every phone we build is arm64. Everything lands in /product and
# /system_ext, so generic_system.mk's /system allowlist is not involved.
# Off by default on x86_64: MindTheGapps' x86_64 set is stale (Play services
# from 2022, no Google Services Framework), so Play services and Google's setup
# wizard crash. x86_64 builds get Lineage's (Genie's) setup wizard instead.
GENIE_GAPPS_ARCH := $(if $(filter %_x86_64,$(TARGET_PRODUCT)),x86_64,arm64)
WITH_GMS ?= $(if $(filter x86_64,$(GENIE_GAPPS_ARCH)),false,true)
ifneq ($(WITH_GMS),false)
  GENIE_GAPPS_MK := vendor/gapps/$(GENIE_GAPPS_ARCH)/$(GENIE_GAPPS_ARCH)-vendor.mk
  ifneq ($(wildcard $(GENIE_GAPPS_MK)),)
    $(call inherit-product, $(GENIE_GAPPS_MK))
  else
    $(warning Genie: $(GENIE_GAPPS_MK) not found, building without Google apps)
  endif
endif
