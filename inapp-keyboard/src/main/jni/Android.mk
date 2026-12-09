# cdict (https://github.com/Julow/cdict, MIT, commit 4e29981): the dictionary engine behind
# Unexpected Keyboard's word suggestions, vendored as upstream builds it (vendor/Android.mk).
LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_C_INCLUDES += $(LOCAL_PATH)/cdict
LOCAL_SRC_FILES := cdict/libcdict.c cdict/juloo_cdict_Cdict.c
LOCAL_MODULE := libcdict_java
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384
include $(BUILD_SHARED_LIBRARY)
