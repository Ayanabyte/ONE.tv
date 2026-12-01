/* Harmless ABI marker; no vendor calls, no JNI, no credentials. */
int one_tv_abi_bits(void) { return sizeof(void*) * 8; }
