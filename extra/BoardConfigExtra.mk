#
# SPDX-FileCopyrightText: The Genie Project
# SPDX-License-Identifier: Apache-2.0
#

# Board settings for Genie, read after the device's own BoardConfig.mk
# (build/make/core/board_config.mk includes vendor/extra/BoardConfigExtra.mk;
# manifest/snippets/genie.xml copies this file there).

# Emulator images: Lineage's SDK products give the dynamic partitions 2 GiB or
# less, which fits Lineage without Google apps but not with them (system,
# system_ext, product and vendor come to about 2.9 GB). Raise the group to
# 4 GiB, and super to that plus 8 MiB of metadata, as goldfish computes it.
# Real devices keep their own partition layout.
ifneq ($(filter lineage_sdk_phone_%,$(TARGET_PRODUCT)),)
  BOARD_EMULATOR_DYNAMIC_PARTITIONS_SIZE := 4294967296
  BOARD_SUPER_PARTITION_SIZE := $(shell expr $(BOARD_EMULATOR_DYNAMIC_PARTITIONS_SIZE) + 8388608)
endif
