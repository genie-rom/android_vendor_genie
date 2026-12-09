# SPDX-FileCopyrightText: The Genie Project
# SPDX-License-Identifier: Apache-2.0

# Lineage's common.mk inherits vendor/extra/product.mk if it exists: the hook
# that pulls Genie into every Lineage product without patching Lineage.
# This file lives in vendor/genie/extra/ and is copied to vendor/extra/ by the
# manifest (copyfile) or by tools/build-box push.
$(call inherit-product, vendor/genie/genie.mk)
