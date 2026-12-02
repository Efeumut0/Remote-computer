using PcRemoteAgent.Services;
using System.Diagnostics;
using System.Runtime.InteropServices;

unsafe {
    // Color oracle: limited-range BT.601 black/white and red/green/blue, no alpha contribution.
    foreach (var (b,g,r,y,u,v) in new[] { (0,0,0,16,128,128), (255,255,255,235,128,128),
        (0,0,255,82,90,240), (0,255,0,144,54,34), (255,0,0,41,240,110) }) {
        var pixels = new byte[16]; for(var i=0;i<4;i++){pixels[i*4]=(byte)b; pixels[i*4+1]=(byte)g; pixels[i*4+2]=(byte)r;}
        fixed(byte* p=pixels) { var got=BgraI420Converter.Convert((nint)p,8,2,2); if(!got.SequenceEqual(new byte[]{(byte)y,(byte)y,(byte)y,(byte)y,(byte)u,(byte)v})) throw new Exception("Color oracle failed"); }
    }
    var random=new Random(13);
    foreach(var (w,h) in new[]{(1280,720),(1920,1088),(2560,1440)}) {
        var stride=w*4+16; var bgra=new byte[stride*h]; random.NextBytes(bgra);
        fixed(byte* p=bgra) {
            var expected=Reference(p,stride,w,h);
            if(!expected.SequenceEqual(BgraI420Converter.Convert((nint)p,stride,w,h))) throw new Exception("Parallel conversion differs from original");
            var inverted=BgraI420Converter.Convert((nint)(p+(h-1)*stride),-stride,w,h);
            if(!inverted.SequenceEqual(Reference(p+(h-1)*stride,-stride,w,h)))throw new Exception("Negative stride mismatch");
            // Warm up both paths; compare median CPU conversion costs, no network/FPS claim.
            var oldTimes=new List<double>(); var newTimes=new List<double>();
            for(var i=0;i<12;i++) {
                var timer=Stopwatch.StartNew(); _=Reference(p,stride,w,h); if(i>2)oldTimes.Add(timer.Elapsed.TotalMilliseconds);
                timer.Restart(); _=BgraI420Converter.Convert((nint)p,stride,w,h); if(i>2)newTimes.Add(timer.Elapsed.TotalMilliseconds);
            }
            Console.WriteLine($"PASS {w}x{h}, padded/negative stride, exact old bytes; median previous {oldTimes.Order().ElementAt(4):F2}ms, parallel {newTimes.Order().ElementAt(4):F2}ms");
        }
    }
}
Console.WriteLine("PASS color/geometry/ownership. Conversion benchmark is not a physical WebRTC throughput test.");

static unsafe byte[] Reference(byte* p,int stride,int w,int h) {
    var n=w*h;var result=new byte[n*3/2];
    for(var y=0;y<h;y++)for(var x=0;x<w;x++){var s=p+y*stride+x*4; result[y*w+x]=(byte)(((66*s[2]+129*s[1]+25*s[0]+128)>>8)+16);}
    for(var y=0;y<h/2;y++)for(var x=0;x<w/2;x++){
        var a=p+y*2*stride+x*8;var b=a+4;var c=a+stride;var d=c+4;
        var r=(a[2]+b[2]+c[2]+d[2])>>2;var g=(a[1]+b[1]+c[1]+d[1])>>2;var blue=(a[0]+b[0]+c[0]+d[0])>>2;
        result[n+y*w/2+x]=(byte)Math.Clamp(((-38*r-74*g+112*blue+128)>>8)+128,0,255);
        result[n+n/4+y*w/2+x]=(byte)Math.Clamp(((112*r-94*g-18*blue+128)>>8)+128,0,255);
    }return result;
}
