using Vpx.Net;
using SIPSorceryMedia.Abstractions;
using System.Diagnostics;

foreach (var (width, height) in new[] { (1280,720), (1920,1088), (2560,1440) })
{
    using var encoder = new Vp8NetVideoEncoderEndPoint();
    byte[]? sample = null;
    encoder.OnVideoSourceEncodedSample += (_, bytes) => sample = bytes;
    var raw = new byte[width * height * 3 / 2];
    Array.Fill(raw, (byte)128);
    // Block-aligned nonuniform test content checks dimensions and a genuine encoded keyframe.
    for (var y=0;y<height;y++) for(var x=0;x<width;x++) raw[y*width+x]=(byte)(32+(x/32+y/32)%12*16);
    await encoder.StartVideo();
    var timer = Stopwatch.StartNew();
    encoder.ForceKeyFrame();
    encoder.ExternalVideoSourceRawSample(100,width,height,raw,VideoPixelFormatsEnum.I420);
    if (sample is null || sample.Length < 10) throw new Exception($"{width}x{height}: empty encode");
    if ((sample[0]&1)!=0 || sample[3]!=0x9d || sample[4]!=1 || sample[5]!=0x2a)
        throw new Exception("Expected VP8 keyframe header");
    var encodedWidth=(sample[6]|sample[7]<<8)&0x3fff;
    var encodedHeight=(sample[8]|sample[9]<<8)&0x3fff;
    if(encodedWidth!=width || encodedHeight!=height) throw new Exception($"Wrong header geometry {encodedWidth}x{encodedHeight}");
    Console.WriteLine($"PASS VP8 {width}x{height}: keyframe {sample.Length} bytes, encode {timer.ElapsedMilliseconds}ms");
    // The second submitted frame must produce an additional sample as well.
    sample=null;
    encoder.ExternalVideoSourceRawSample(100,width,height,raw,VideoPixelFormatsEnum.I420);
    if(sample is null || sample.Length==0) throw new Exception("Second frame missing");
    await encoder.CloseVideo();
}
Console.WriteLine("These checks verify PC encoding, not Android decode or physical display.");
