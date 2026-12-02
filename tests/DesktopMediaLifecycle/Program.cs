using System.Net.WebSockets;
using System.Reflection;
using System.Text.Json;
using System.Windows.Forms;
using PcRemoteAgent.Services;
using PcRemoteAgent.Contracts;

// No network, camera capture, screen capture or input is started in this teardown test.
using var dispatcher=new Control();
// Creating a Control installs a WinForms context. This console harness has no message pump.
SynchronizationContext.SetSynchronizationContext(null);
using var socket=new ClientWebSocket();
var type=typeof(P2pSessionManager).GetNestedType("P2pRuntime",BindingFlags.NonPublic)!;
var runtime=Activator.CreateInstance(type,BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Instance,null,
    new object[]{"test","screen-video-track",socket,default(JsonElement),new CameraCaptureService(dispatcher),
        (Func<string,JsonElement,CancellationToken,Task<CommandExecutionResult>>)((_,_,_)=>Task.FromResult(CommandExecutionResult.Completed())),
        (Func<CancellationToken,Task<CommandExecutionResult>>)(_=>Task.FromResult(CommandExecutionResult.Completed())),
        (Func<JsonElement,CommandExecutionResult>)(_=>CommandExecutionResult.Completed())},null)!;
object Field(string name)=>type.GetField(name,BindingFlags.Instance|BindingFlags.NonPublic)!.GetValue(runtime)!;
var stop=(CancellationTokenSource)Field("_runtimeStop");
using var external=new CancellationTokenSource();
var lifetime=CancellationTokenSource.CreateLinkedTokenSource(stop.Token,external.Token);
type.GetField("_runtimeLifetime",BindingFlags.Instance|BindingFlags.NonPublic)!.SetValue(runtime,lifetime);
var release=new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
using var registration=lifetime.Token.Register(()=>release.TrySetResult());
var token=lifetime.Token;
var executed=false;
var handler=Task.Run(async()=> { await release.Task; token.ThrowIfCancellationRequested(); executed=true; });
((HashSet<Task>)Field("_channelTasks")).Add(handler);
await ((IAsyncDisposable)runtime).DisposeAsync().AsTask().WaitAsync(TimeSpan.FromSeconds(3));
if(executed || !handler.IsCompleted || !token.IsCancellationRequested) throw new Exception("Teardown lost cancellation or failed to drain handler");
Console.WriteLine("PASS: runtime stop reaches pending handler before linked lifetime disposal; teardown drains cancelled task.");

foreach (var reason in new[] { "peer-left", "peer-unavailable", "error" })
{
    using var orphanSocket = new ClientWebSocket();
    var orphan = Activator.CreateInstance(type, BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Instance, null,
        new object[]{"test", "pc-audio", orphanSocket, default(JsonElement), new CameraCaptureService(dispatcher),
            (Func<string,JsonElement,CancellationToken,Task<CommandExecutionResult>>)((_,_,_)=>Task.FromResult(CommandExecutionResult.Completed())),
            (Func<CancellationToken,Task<CommandExecutionResult>>)(_=>Task.FromResult(CommandExecutionResult.Completed())),
            (Func<JsonElement,CommandExecutionResult>)(_=>CommandExecutionResult.Completed())}, null)!;
    var orphanStop = (CancellationTokenSource)type.GetField("_runtimeStop", BindingFlags.Instance|BindingFlags.NonPublic)!.GetValue(orphan)!;
    var signal = (Task)type.GetMethod("HandleSignalMessageAsync", BindingFlags.Instance|BindingFlags.NonPublic)!
        .Invoke(orphan, new object[]{JsonSerializer.Serialize(new { type = reason }), CancellationToken.None})!;
    await signal;
    if (!orphanStop.IsCancellationRequested) throw new Exception($"Orphan media survives {reason}");
    await ((IAsyncDisposable)orphan).DisposeAsync();
    Console.WriteLine($"PASS: {reason} terminates runtime even when DataChannel stop was lost.");
}

// No STUN server or remote endpoint is used: test the early-candidate boundary only.
using var earlySocket = new ClientWebSocket();
var early = Activator.CreateInstance(type, BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Instance, null,
    new object[]{"test", "screen-video-track", earlySocket, default(JsonElement), new CameraCaptureService(dispatcher),
        (Func<string,JsonElement,CancellationToken,Task<CommandExecutionResult>>)((_,_,_)=>Task.FromResult(CommandExecutionResult.Completed())),
        (Func<CancellationToken,Task<CommandExecutionResult>>)(_=>Task.FromResult(CommandExecutionResult.Completed())),
        (Func<JsonElement,CommandExecutionResult>)(_=>CommandExecutionResult.Completed())}, null)!;
var peer = new SIPSorcery.Net.RTCPeerConnection(new SIPSorcery.Net.RTCConfiguration());
type.GetField("_peerConnection", BindingFlags.Instance|BindingFlags.NonPublic)!.SetValue(early, peer);
using var candidateDoc = JsonDocument.Parse("""{"candidate":"candidate:1 1 udp 2122260223 192.168.1.101 40000 typ host","sdpMid":"0","sdpMLineIndex":0}""");
type.GetMethod("AddRemoteIceCandidate", BindingFlags.Instance|BindingFlags.NonPublic)!.Invoke(early, new object[]{candidateDoc.RootElement});
var candidates = (System.Collections.ICollection)type.GetField("_pendingRemoteIce", BindingFlags.Instance|BindingFlags.NonPublic)!.GetValue(early)!;
if (candidates.Count != 1) throw new Exception("Early LAN candidate disappeared before SDP");
await ((IAsyncDisposable)early).DisposeAsync();
Console.WriteLine("PASS: early LAN host candidate is retained until remote SDP is installed.");

var folder = Directory.CreateTempSubdirectory("p2p-upload-test-");
try
{
    var final = Path.Combine(folder.FullName, "target.txt");
    var temporary = Path.Combine(folder.FullName, "upload.tmp");
    await File.WriteAllTextAsync(final, "original");
    var body = System.Text.Encoding.UTF8.GetBytes("new contents");
    var hash = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(body));
    var uploadType = type.GetNestedType("FileUploadState", BindingFlags.NonPublic)!;
    var uploads = (System.Collections.IDictionary)type.GetField("_uploads", BindingFlags.Instance | BindingFlags.NonPublic)!.GetValue(early)!;
    var complete = type.GetMethod("CompleteFileUploadAsync", BindingFlags.Instance | BindingFlags.NonPublic)!;
    using var request = JsonDocument.Parse("""{"transferId":"test-upload"}""");
    foreach (var valid in new[] { false, true })
    {
        var stream = File.Create(temporary);
        await stream.WriteAsync(body);
        var upload = Activator.CreateInstance(uploadType, final, temporary, stream, valid ? hash : new string('0', 64), (long)body.Length)!;
        uploadType.GetProperty("BytesWritten")!.SetValue(upload, (long)body.Length);
        uploads.Add("test-upload", upload);
        var task = (Task)complete.Invoke(early, new object?[] { null, request.RootElement, CancellationToken.None })!;
        try { await task; }
        catch (InvalidOperationException) when (!valid) { }
        catch (ObjectDisposedException) when (valid) { } // Completion ACK uses the already disposed test runtime.
        catch (NullReferenceException) when (valid) { } // This test does not create a DataChannel.
        if (File.Exists(temporary) || await File.ReadAllTextAsync(final) != (valid ? "new contents" : "original"))
            throw new Exception("Upload finalization lost verified data or damaged the existing target.");
    }
    Console.WriteLine("PASS: P2P upload validates before replacement and cleans temporary files.");
}
finally { folder.Delete(recursive: true); }
