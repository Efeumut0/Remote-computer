namespace PcRemoteAgent.Services;

/// <summary>Independent two-row bands, bit-identical to the previous limited-range BT.601 conversion.</summary>
public static class BgraI420Converter
{
    public static unsafe byte[] Convert(nint source, int stride, int width, int height, bool parallel = true)
    {
        if (source == 0 || width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0 || Math.Abs((long)stride) < width * 4L)
            throw new ArgumentException("Even nonempty BGRA geometry and a valid stride are required.");
        var pixels = checked(width * height);
        var output = new byte[checked(pixels + pixels / 2)];
        fixed (byte* destination = output)
        {
            var target = (nint)destination;
            void Band(int band)
            {
                var row0 = (byte*)source + (band * 2L) * stride;
                var row1 = row0 + stride;
                var y0 = (byte*)target + band * 2 * width;
                var y1 = y0 + width;
                var u = (byte*)target + pixels + band * (width / 2);
                var v = (byte*)target + pixels + pixels / 4 + band * (width / 2);
                for (var x = 0; x < width; x += 2)
                {
                    var a = row0 + x * 4; var b = a + 4;
                    var c = row1 + x * 4; var d = c + 4;
                    y0[x] = Luma(a); y0[x + 1] = Luma(b);
                    y1[x] = Luma(c); y1[x + 1] = Luma(d);
                    var red = (a[2] + b[2] + c[2] + d[2]) >> 2;
                    var green = (a[1] + b[1] + c[1] + d[1]) >> 2;
                    var blue = (a[0] + b[0] + c[0] + d[0]) >> 2;
                    u[x / 2] = (byte)Math.Clamp(((-38 * red - 74 * green + 112 * blue + 128) >> 8) + 128, 0, 255);
                    v[x / 2] = (byte)Math.Clamp(((112 * red - 94 * green - 18 * blue + 128) >> 8) + 128, 0, 255);
                }
            }
            if (parallel && pixels >= 1280 * 720 && Environment.ProcessorCount > 2)
                Parallel.For(0, height / 2, new ParallelOptions { MaxDegreeOfParallelism = Math.Min(4, Environment.ProcessorCount - 1) }, Band);
            else for (var band = 0; band < height / 2; band++) Band(band);
        }
        return output;
    }

    private static unsafe byte Luma(byte* p) => (byte)(((66 * p[2] + 129 * p[1] + 25 * p[0] + 128) >> 8) + 16);
}
