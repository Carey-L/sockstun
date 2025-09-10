/*
 ============================================================================
 Name        : hev-logger.h
 Author      : hev <r@hev.cc>
 Copyright   : Copyright (c) 2019 - 2023 hev
 Description : Logger
 ============================================================================
 */

#ifndef __HEV_LOGGER_H__
#define __HEV_LOGGER_H__

#include "../android/log.h"

#define LOG_TAG "lws"

#define LOG_D(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)
#define LOG_I(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOG_W(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOG_E(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#define LOG_ON() hev_logger_enabled (HEV_LOGGER_UNSET)
#define LOG_ON_D() hev_logger_enabled (HEV_LOGGER_DEBUG)
#define LOG_ON_I() hev_logger_enabled (HEV_LOGGER_INFO)
#define LOG_ON_W() hev_logger_enabled (HEV_LOGGER_WARN)
#define LOG_ON_E() hev_logger_enabled (HEV_LOGGER_ERROR)

typedef enum
{
    HEV_LOGGER_DEBUG,
    HEV_LOGGER_INFO,
    HEV_LOGGER_WARN,
    HEV_LOGGER_ERROR,
    HEV_LOGGER_UNSET,
} HevLoggerLevel;

int hev_logger_init (HevLoggerLevel level, const char *path);
void hev_logger_fini (void);

int hev_logger_enabled (HevLoggerLevel level);
void hev_logger_log (HevLoggerLevel level, const char *fmt, ...);

#endif /* __HEV_LOGGER_H__ */
