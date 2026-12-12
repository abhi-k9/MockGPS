LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := mockgps_renderer
LOCAL_SRC_FILES := vulkan_probe.c
LOCAL_LDLIBS := -lvulkan
include $(BUILD_SHARED_LIBRARY)
