/* Non-variadic shim for curl_easy_setopt, built for Debian ARMHF. */
typedef int (*curl_setopt_fn)(void *easy, int option, ...);

int aladin_curl_setopt_long(void *fn, void *easy, int option, long long value)
{
    return ((curl_setopt_fn)fn)(easy, option, (long)value);
}

int aladin_curl_setopt_ptr(void *fn, void *easy, int option, void *value)
{
    return ((curl_setopt_fn)fn)(easy, option, value);
}

int aladin_curl_setopt_string(void *fn, void *easy, int option, const char *value)
{
    return ((curl_setopt_fn)fn)(easy, option, value);
}
