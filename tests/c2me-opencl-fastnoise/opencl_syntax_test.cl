#include "fastnoise_opencl.cl"

kernel void mspell_test(global double *out) {
    ulong i = get_global_id(0);
    if (i < 6) {
        out[i] = (double)mspell_fnl_noise3d((double)i - 2.0, 64.0, -23.0,
            1337, 0.01f, (int)i, 1, 1, 3, 0x1.24924ap-1f, 2.0f, 0.5f, 0.25f, 2.0f, 1, 1, 1.0f);
    }
}
