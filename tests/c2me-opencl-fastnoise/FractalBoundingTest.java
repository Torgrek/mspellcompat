import java.lang.reflect.Method;

public final class FractalBoundingTest {
    private FractalBoundingTest() {
    }

    public static void main(String[] args) throws Exception {
        Class<?> bridge = Class.forName("com.misp.mspellcompat.compat.c2me.OpenCLFastNoiseCompat");
        Method method = bridge.getDeclaredMethod("fractalBounding", float.class, int.class);
        method.setAccessible(true);

        assertBits(method, 0.5f, 1, 0x3f800000);
        assertBits(method, -0.5f, 2, 0x3f2aaaab);
        assertBits(method, 0.75f, 3, 0x3edd67c9);
        assertBits(method, 0.0f, 5, 0x3f800000);
        assertBits(method, 0.9f, 6, 0x3e5a8ada);
        assertBits(method, 0.5f, 0, 0x3f800000);
        System.out.println("FractalBoundingTest: 6 exact float fixtures passed");
    }

    private static void assertBits(Method method, float gain, int octaves, int expectedBits) throws Exception {
        float actual = (float) method.invoke(null, gain, octaves);
        int actualBits = Float.floatToIntBits(actual);
        if (actualBits != expectedBits) {
            throw new AssertionError("gain=" + gain + ", octaves=" + octaves
                    + ": expected 0x" + Integer.toHexString(expectedBits)
                    + ", got 0x" + Integer.toHexString(actualBits));
        }
    }
}
