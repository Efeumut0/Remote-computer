using PcRemoteAgent.Services;

static void Equal(int expected, int actual, string name)
{
    if (expected != actual) throw new Exception($"{name}: expected {expected}, got {actual}");
}
var full = VideoGeometry.Create(2560, 1440, 0, 0);
Equal(2560, full.ContentWidth, "Original width");
Equal(1440, full.ContentHeight, "Original height");
Equal(2560, full.EncodedWidth, "Original encoded width");
var hd = VideoGeometry.Create(2560, 1440, 1920, 1080);
Equal(1920, hd.ContentWidth, "1080p content width");
Equal(1080, hd.ContentHeight, "1080p content height must not be squashed to 1072");
Equal(1088, hd.EncodedHeight, "Encoder bottom padding");
var small = VideoGeometry.Create(1280, 720, 1920, 1080);
Equal(1280, small.ContentWidth, "No upscale");
Equal(720, small.EncodedHeight, "720p no padding");
var portrait = VideoGeometry.Create(1440, 2560, 1920, 1080);
Equal(608, portrait.ContentWidth, "Portrait aspect fit rounded");
Equal(1080, portrait.ContentHeight, "Portrait height limit");
foreach (var (w,h) in new[] { (2560,1440), (1920,1080), (1280,720), (3440,1440), (1365,767) })
{
    var g = VideoGeometry.Create(w,h,0,0);
    Equal(w,g.ContentWidth,"Unscaled source width");
    Equal(h,g.ContentHeight,"Unscaled source height");
    Equal(0,g.EncodedWidth % 16,"Width aligned");
    Equal(0,g.EncodedHeight % 16,"Height aligned");
    if (g.EncodedWidth < w || g.EncodedHeight < h) throw new Exception("Padding truncated content");
}
try { VideoGeometry.Create(0,1440,0,0); throw new Exception("Invalid geometry accepted"); }
catch (ArgumentOutOfRangeException) { }
Console.WriteLine("PASS: video geometry original/1080p/720p/portrait/ultrawide/odd-size/invalid.");
var clock = new VideoFrameClock();
Equal(33,(int)clock.Next(1000,33),"First frame target interval");
Equal(125,(int)clock.Next(1125,33),"Slow encoder uses real elapsed time");
Equal(1,(int)clock.Next(1125,33),"Nonzero interval");
Equal(1000,(int)clock.Next(9000,33),"Discontinuity bounded");
Console.WriteLine("PASS: real-time RTP frame duration.");
