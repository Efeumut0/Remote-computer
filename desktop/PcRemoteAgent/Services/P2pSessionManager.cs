using System.Collections.Concurrent;
using System.Buffers.Binary;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Net.WebSockets;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Contracts;
using SIPSorcery.Net;
using SIPSorceryMedia.Abstractions;
using Vpx.Net;

namespace PcRemoteAgent.Services;

public sealed class P2pSessionManager : IDisposable
{
    private const int MaxTextChunkBytes = 16 * 1024;
    private const int MaxBinaryFrameBytes = 2 * 1024 * 1024;
    private const ulong LiveFrameBufferedSoftThresholdBytes = 1536UL * 1024UL;
    private const ulong LiveFrameBufferedHardDropThresholdBytes = 6UL * 1024UL * 1024UL;
    private const int LiveFrameBackpressureDelayMs = 40;
    private const int AdaptiveQualityStep = 6;
    private const int AdaptiveQualityMin = 30;
    private const int VideoTrackQueueSoftLimit = 4;
    private const int VideoTrackQueueHardLimit = 12;
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    private readonly AgentSettings _settings;
    private readonly Control _dispatcher;
    private readonly CameraCaptureService _cameraCaptureService;
    private readonly Func<string, JsonElement, CancellationToken, Task<CommandExecutionResult>> _inputExecutor;
    private readonly Func<CancellationToken, Task<CommandExecutionResult>> _systemInfoProvider;
    private readonly Func<JsonElement, CommandExecutionResult> _processIconsProvider;
    private readonly ConcurrentDictionary<string, CancellationTokenSource> _sessions = new(StringComparer.OrdinalIgnoreCase);

    public P2pSessionManager(
        AgentSettings settings,
        Control dispatcher,
        Func<string, JsonElement, CancellationToken, Task<CommandExecutionResult>> inputExecutor,
        Func<CancellationToken, Task<CommandExecutionResult>> systemInfoProvider,
        Func<JsonElement, CommandExecutionResult> processIconsProvider)
    {
        _settings = settings;
        _dispatcher = dispatcher;
        _cameraCaptureService = new CameraCaptureService(dispatcher);
        _inputExecutor = inputExecutor;
        _systemInfoProvider = systemInfoProvider;
        _processIconsProvider = processIconsProvider;
    }

    public CommandExecutionResult StartSession(JsonElement payload)
    {
        var sessionId = ReadRequiredString(payload, "sessionId");
        var feature = ReadRequiredString(payload, "feature");
        if (string.IsNullOrWhiteSpace(_settings.WorkerBaseUrl)
            || string.IsNullOrWhiteSpace(_settings.PcId)
            || string.IsNullOrWhiteSpace(_settings.AgentSecret))
        {
            return CommandExecutionResult.Failed("P2P icin PC ajaninin Worker'a bagli ve eslesmis olmasi gerekiyor.");
        }

        var clonedPayload = payload.Clone();
        // Active user playback has no arbitrary wall-clock limit. Runtime setup, failed
        // ICE, peer departure and signaling keep-alive each have their own termination.
        var cts = new CancellationTokenSource();
        if (!_sessions.TryAdd(sessionId, cts))
        {
            cts.Dispose();
            return CommandExecutionResult.Completed(new { p2p = true, sessionId, feature, alreadyRunning = true });
        }

        _ = Task.Run(async () =>
        {
            try
            {
                await RunSessionAsync(sessionId, feature, clonedPayload, cts.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                AppLogger.Info("P2P", $"P2P oturumu kapandi: {feature}/{sessionId}");
            }
            catch (Exception exception)
            {
                AppLogger.Error("P2P", $"P2P oturumu hata verdi: {feature}/{sessionId}", exception);
            }
            finally
            {
                if (_sessions.TryRemove(sessionId, out var removed))
                {
                    removed.Dispose();
                }
            }
        });

        return CommandExecutionResult.Completed(new { p2p = true, sessionId, feature, accepted = true });
    }

    public void Dispose()
    {
        foreach (var session in _sessions.Values)
        {
            try
            {
                session.Cancel();
                session.Dispose();
            }
            catch
            {
                // Best effort shutdown.
            }
        }

        _sessions.Clear();
    }

    private async Task RunSessionAsync(string sessionId, string feature, JsonElement payload, CancellationToken cancellationToken)
    {
        using var socket = new ClientWebSocket();
        socket.Options.KeepAliveInterval = TimeSpan.FromSeconds(15);
        socket.Options.KeepAliveTimeout = TimeSpan.FromSeconds(30);
        socket.Options.SetRequestHeader("x-pc-id", _settings.PcId);
        socket.Options.SetRequestHeader("x-agent-secret", _settings.AgentSecret);

        var uri = BuildP2pSocketUri(sessionId, feature);
        using (var connect = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken))
        {
            connect.CancelAfter(TimeSpan.FromSeconds(15));
            await socket.ConnectAsync(uri, connect.Token).ConfigureAwait(false);
        }
        AppLogger.Info("P2P", $"P2P sinyal baglantisi kuruldu: {feature}/{sessionId}");

        await using var runtime = new P2pRuntime(
            sessionId,
            feature,
            socket,
            payload,
            _cameraCaptureService,
            _inputExecutor,
            _systemInfoProvider,
            _processIconsProvider);
        await runtime.RunAsync(cancellationToken).ConfigureAwait(false);
    }

    private Uri BuildP2pSocketUri(string sessionId, string feature)
    {
        var baseUri = new Uri(WorkerApiClient.NormalizeBaseUrl(_settings.WorkerBaseUrl));
        var builder = new UriBuilder(baseUri)
        {
            Scheme = baseUri.Scheme.Equals("https", StringComparison.OrdinalIgnoreCase) ? "wss" : "ws",
            Path = CombineUrlPath(baseUri.AbsolutePath, "/api/pc/p2p/connect"),
            Query = $"sessionId={Uri.EscapeDataString(sessionId)}&feature={Uri.EscapeDataString(feature)}",
        };

        return builder.Uri;
    }

    private static string CombineUrlPath(string basePath, string childPath)
    {
        var prefix = string.IsNullOrWhiteSpace(basePath) || basePath == "/" ? string.Empty : basePath.TrimEnd('/');
        return $"{prefix}/{childPath.TrimStart('/')}";
    }

    private static string ReadRequiredString(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object
            || !payload.TryGetProperty(propertyName, out var property)
            || property.ValueKind != JsonValueKind.String
            || string.IsNullOrWhiteSpace(property.GetString()))
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        return property.GetString()!.Trim();
    }

    private sealed class P2pRuntime : IAsyncDisposable
    {
        private readonly string _sessionId;
        private readonly string _feature;
        private readonly ClientWebSocket _socket;
        private readonly JsonElement _startPayload;
        private readonly CameraCaptureService _cameraCaptureService;
        private readonly Func<string, JsonElement, CancellationToken, Task<CommandExecutionResult>> _inputExecutor;
        private readonly Func<CancellationToken, Task<CommandExecutionResult>> _systemInfoProvider;
        private readonly Func<JsonElement, CommandExecutionResult> _processIconsProvider;
        private readonly SemaphoreSlim _socketSendLock = new(1, 1);
        private readonly SemaphoreSlim _channelSendLock = new(1, 1);
        private CancellationTokenSource _mediaCts = new();
        private Task? _mediaTask;
        private readonly SemaphoreSlim _mediaStartLock = new(1, 1);
        private readonly CancellationTokenSource _runtimeStop = new();
        private readonly Queue<RTCIceCandidateInit> _pendingRemoteIce = new();
        private bool _remoteDescriptionReady;
        private CancellationTokenSource? _runtimeLifetime;
        private readonly object _channelTasksLock = new();
        private readonly HashSet<Task> _channelTasks = new();
        private Task _fileTransferTail = Task.CompletedTask;
        private bool _disposing;
        private readonly Dictionary<string, FileUploadState> _uploads = new(StringComparer.OrdinalIgnoreCase);

        private RTCPeerConnection? _peerConnection;
        private RTCDataChannel? _dataChannel;
        private Vp8NetVideoEncoderEndPoint? _videoEndpoint;
        private readonly TaskCompletionSource<IReadOnlyList<VideoFormat>> _videoFormatsNegotiated = new(TaskCreationOptions.RunContinuationsAsynchronously);
        private bool _videoFormatNegotiated;
        private bool _videoEndpointStarted;
        private bool _firstVideoRawStatusSent;
        private bool _firstVideoEncodedStatusSent;
        private bool _videoNoEncodedStatusSent;
        private string _localVideoFormatSummary = "-";
        private string _lastVideoSourceError = string.Empty;
        private WasapiLoopbackCapture? _loopbackCapture;
        private WaveInEvent? _microphoneCapture;
        private IWavePlayer? _phoneMicOutput;
        private BufferedWaveProvider? _phoneMicBuffer;
        private long _phoneMicPacketsReceived;
        private long _phoneMicBytesReceived;
        private long _lastPhoneMicStatusTicks;
        private long _lastLiveFrameDropLogTicks;
        private long _lastLiveFrameStatsTicks;
        private long _lastLiveFrameStatsCount;
        private long _liveFrameSequence;
        private long _rawVideoFramesSubmitted;
        private long _encodedVideoSamplesSent;
        private int _adaptiveQualityOffset;
        private long _lastAdaptiveAdjustmentTicks;
        private Bitmap? _reusableScreenBitmap;
        private int _reusableScreenBitmapWidth;
        private int _reusableScreenBitmapHeight;
        private Bitmap? _reusableEncodedBitmap;
        private VideoGeometry? _lastVideoGeometry;
        private long _lastVideoTrackStatsTicks;
        private long _lastVideoTrackStatsEncodedCount;
        private long _lastVideoTrackStatsRawCount;
        private long _lastKeyFrameForceTicks;
        private long _videoTrackStartTicks;
        private readonly VideoFrameClock _frameClock = new();
        private double _lastCaptureMs;
        private double _lastEncodeMs;
        private int _lastEncodedBytes;
        private long _encodedVideoBytes;
        private long _lastStatsVideoBytes;
        private double _lastTransportMs;
        private readonly ConcurrentDictionary<string, byte> _loggedLocalIceCandidates = new(StringComparer.OrdinalIgnoreCase);
        private readonly ConcurrentDictionary<string, byte> _loggedRemoteIceCandidates = new(StringComparer.OrdinalIgnoreCase);

        public P2pRuntime(
            string sessionId,
            string feature,
            ClientWebSocket socket,
            JsonElement startPayload,
            CameraCaptureService cameraCaptureService,
            Func<string, JsonElement, CancellationToken, Task<CommandExecutionResult>> inputExecutor,
            Func<CancellationToken, Task<CommandExecutionResult>> systemInfoProvider,
            Func<JsonElement, CommandExecutionResult> processIconsProvider)
        {
            _sessionId = sessionId;
            _feature = feature;
            _socket = socket;
            _startPayload = startPayload;
            _cameraCaptureService = cameraCaptureService;
            _inputExecutor = inputExecutor;
            _systemInfoProvider = systemInfoProvider;
            _processIconsProvider = processIconsProvider;
        }

        public async Task RunAsync(CancellationToken cancellationToken)
        {
            _runtimeStop.CancelAfter(TimeSpan.FromSeconds(30));
            _runtimeLifetime = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, _runtimeStop.Token);
            _peerConnection = CreatePeerConnection(_runtimeLifetime.Token);
            try { await ReceiveSignalingLoopAsync(_runtimeLifetime.Token).ConfigureAwait(false); }
            finally { _runtimeLifetime.Cancel(); }
        }

        public async ValueTask DisposeAsync()
        {
            Task[] pending;
            lock (_channelTasksLock)
            {
                _disposing = true;
                pending = _channelTasks.ToArray();
            }
            _runtimeStop.Cancel();
            _mediaCts.Cancel();
            try { await Task.WhenAll(pending).ConfigureAwait(false); }
            catch (OperationCanceledException) { }
            catch (Exception error) { AppLogger.Warn("P2P", $"Kanal kapanisinda islem sonlandi: {error.Message}"); }
            if (_mediaTask is not null)
            {
                try { await _mediaTask.ConfigureAwait(false); }
                catch (OperationCanceledException) { }
            }
            StopAudioCaptures();
            StopPhoneMicPlayback();
            _videoEndpoint?.CloseVideo();
            _videoEndpoint?.Dispose();
            _videoEndpoint = null;
            foreach (var upload in _uploads.Values)
            {
                upload.Dispose();
            }

            _uploads.Clear();
            _peerConnection?.Close("P2P session disposed");
            _peerConnection?.Dispose();
            _reusableScreenBitmap?.Dispose();
            _reusableScreenBitmap = null;
            _reusableEncodedBitmap?.Dispose();
            _reusableEncodedBitmap = null;
            _mediaCts.Dispose();
            _mediaStartLock.Dispose();
            _socketSendLock.Dispose();
            _channelSendLock.Dispose();
            _runtimeLifetime?.Dispose();
            _runtimeStop.Dispose();
        }

        private RTCPeerConnection CreatePeerConnection(CancellationToken cancellationToken)
        {
            var config = new RTCConfiguration
            {
                iceServers = ParseIceServers(_startPayload),
                iceTransportPolicy = RTCIceTransportPolicy.all,
                bundlePolicy = RTCBundlePolicy.max_bundle,
                rtcpMuxPolicy = RTCRtcpMuxPolicy.require,
                X_ICEIncludeAllInterfaceAddresses = true,
                X_GatherTimeoutMs = 5000,
            };
            var peerConnection = new RTCPeerConnection(config);
            AppLogger.Info("P2P", $"P2P ICE lokal ag adaylari acik: {_feature}/{_sessionId}");

            peerConnection.ondatachannel += channel =>
            {
                _dataChannel = channel;
                AttachDataChannel(channel, cancellationToken);
            };
            peerConnection.onicecandidate += candidate =>
            {
                if (candidate is null)
                {
                    return;
                }

                LogLocalIceCandidate(candidate);
                _ = SendSocketJsonAsync(new
                {
                    type = "signal",
                    signalType = "ice",
                    candidate = JsonDocument.Parse(candidate.toJSON()).RootElement.Clone(),
                }, cancellationToken);
            };
            peerConnection.onconnectionstatechange += state =>
            {
                AppLogger.Info("P2P", $"P2P peer state {_feature}/{_sessionId}: {state}");
                if (_disposing) return;
                if (state is RTCPeerConnectionState.failed or RTCPeerConnectionState.closed)
                {
                    _runtimeStop.Cancel();
                }
                else if (state == RTCPeerConnectionState.disconnected)
                    _runtimeStop.CancelAfter(TimeSpan.FromSeconds(20));
                else if (state == RTCPeerConnectionState.connected && _dataChannel?.readyState == RTCDataChannelState.open)
                    _runtimeStop.CancelAfter(Timeout.InfiniteTimeSpan);
            };
            peerConnection.oniceconnectionstatechange += state =>
            {
                AppLogger.Info("P2P", $"P2P ICE state {_feature}/{_sessionId}: {state}");
            };
            peerConnection.onicegatheringstatechange += state =>
            {
                AppLogger.Info("P2P", $"P2P ICE gathering {_feature}/{_sessionId}: {state}");
            };
            peerConnection.onicecandidateerror += (candidate, error) =>
            {
                AppLogger.Warn("P2P", $"P2P ICE aday hatasi {_feature}/{_sessionId}: {SummarizeIceCandidate(candidate)} - {error}");
            };

            ConfigureLocalVideoTrackIfNeeded(peerConnection);
            return peerConnection;
        }

        private void ConfigureLocalVideoTrackIfNeeded(RTCPeerConnection peerConnection)
        {
            if (_feature is not ("screen-video-track" or "camera-video-track"))
            {
                return;
            }

            _videoEndpoint = new Vp8NetVideoEncoderEndPoint();
            var sourceFormats = _videoEndpoint.GetVideoSourceFormats();
            var vp8Formats = sourceFormats
                .Where(format => string.Equals(format.FormatName, "VP8", StringComparison.OrdinalIgnoreCase))
                .ToList();
            var trackFormats = vp8Formats.Count > 0 ? vp8Formats : sourceFormats;
            _localVideoFormatSummary = DescribeVideoFormats(trackFormats);
            AppLogger.Info("P2P", $"P2P video local formats {_feature}/{_sessionId}: {_localVideoFormatSummary}");

            var videoTrack = new MediaStreamTrack(trackFormats, MediaStreamStatusEnum.SendOnly);
            peerConnection.addTrack(videoTrack);
            _videoEndpoint.OnVideoSourceEncodedSample += (durationRtpUnits, sample) =>
            {
                var count = Interlocked.Increment(ref _encodedVideoSamplesSent);
                _lastEncodedBytes = sample.Length;
                Interlocked.Add(ref _encodedVideoBytes, sample.Length);
                if (count == 1)
                {
                    AppLogger.Info("P2P", $"P2P video ilk encoded sample {_feature}/{_sessionId}: {sample.Length} byte.");
                }
                var sendStarted = System.Diagnostics.Stopwatch.GetTimestamp();
                peerConnection.SendVideo(durationRtpUnits, sample);
                _lastTransportMs = System.Diagnostics.Stopwatch.GetElapsedTime(sendStarted).TotalMilliseconds;
            };
            _videoEndpoint.OnVideoSourceError += error =>
            {
                _lastVideoSourceError = error ?? string.Empty;
                AppLogger.Warn("P2P", $"P2P video source error {_feature}/{_sessionId}: {_lastVideoSourceError}");
            };
            peerConnection.OnVideoFormatsNegotiated += formats =>
            {
                var negotiatedFormats = formats.ToList();
                _videoFormatNegotiated = negotiatedFormats.Count > 0;
                AppLogger.Info("P2P", $"P2P video negotiated formats {_feature}/{_sessionId}: {DescribeVideoFormats(negotiatedFormats)}");
                if (negotiatedFormats.Count > 0)
                {
                    _videoEndpoint.SetVideoSourceFormat(negotiatedFormats.First());
                }
                _videoFormatsNegotiated.TrySetResult(negotiatedFormats);
            };
        }

        private void AttachDataChannel(RTCDataChannel channel, CancellationToken cancellationToken)
        {
            channel.onopen += () =>
            {
                if (_disposing) return;
                _runtimeStop.CancelAfter(Timeout.InfiniteTimeSpan);
                AppLogger.Info("P2P", $"P2P DataChannel acildi: {_feature}/{_sessionId}");
                _ = SendChannelJsonAsync(channel, new
                {
                    kind = "pc-ready",
                    feature = _feature,
                    sessionId = _sessionId,
                }, cancellationToken);
            };
            channel.onclose += () =>
            {
                AppLogger.Info("P2P", $"P2P DataChannel kapandi: {_feature}/{_sessionId}");
                if (!_disposing) _runtimeStop.Cancel();
            };
            channel.onerror += error =>
            {
                AppLogger.Warn("P2P", $"P2P DataChannel hatasi: {error}");
                if (!_disposing) _runtimeStop.Cancel();
            };
            channel.onmessage += (_, protocol, data) =>
            {
                if (protocol != DataChannelPayloadProtocols.WebRTC_String
                    && protocol != DataChannelPayloadProtocols.WebRTC_String_Empty)
                {
                    return;
                }

                var text = Encoding.UTF8.GetString(data);
                lock (_channelTasksLock)
                {
                    if (_disposing) return;
                    var task = _feature == "file-transfer"
                        ? HandleOrderedFileMessageAsync(_fileTransferTail, channel, text, cancellationToken)
                        : HandleChannelMessageAsync(channel, text, cancellationToken);
                    if (_feature == "file-transfer") _fileTransferTail = task;
                    _channelTasks.Add(task);
                    var continuation = task.ContinueWith(completed =>
                    {
                        lock (_channelTasksLock) _channelTasks.Remove(completed);
                        if (completed.Exception is { } error) AppLogger.Warn("P2P", $"Kanal islemi sonlandi: {error.GetBaseException().Message}");
                    }, CancellationToken.None, TaskContinuationOptions.ExecuteSynchronously, TaskScheduler.Default);
                }
            };
        }

        private async Task HandleOrderedFileMessageAsync(Task previous, RTCDataChannel channel, string text, CancellationToken cancellationToken)
        {
            await previous.ConfigureAwait(false);
            cancellationToken.ThrowIfCancellationRequested();
            await HandleChannelMessageAsync(channel, text, cancellationToken).ConfigureAwait(false);
        }

        private async Task ReceiveSignalingLoopAsync(CancellationToken cancellationToken)
        {
            var buffer = new byte[64 * 1024];
            while (!cancellationToken.IsCancellationRequested && _socket.State == WebSocketState.Open)
            {
                using var stream = new MemoryStream();
                WebSocketReceiveResult result;
                do
                {
                    result = await _socket.ReceiveAsync(buffer, cancellationToken).ConfigureAwait(false);
                    if (result.MessageType == WebSocketMessageType.Close)
                    {
                        return;
                    }
                    stream.Write(buffer, 0, result.Count);
                }
                while (!result.EndOfMessage);

                var text = Encoding.UTF8.GetString(stream.ToArray());
                await HandleSignalMessageAsync(text, cancellationToken).ConfigureAwait(false);
            }
        }

        private async Task HandleSignalMessageAsync(string text, CancellationToken cancellationToken)
        {
            try
            {
                using var document = JsonDocument.Parse(text);
                var root = document.RootElement;
                var type = root.TryGetProperty("type", out var typeElement) ? typeElement.GetString() : null;
                if (type is "peer-left" or "peer-unavailable" or "error")
                {
                    AppLogger.Info("P2P", $"P2P karsi taraf kapandi: {_feature}/{_sessionId}; {type}");
                    _runtimeStop.Cancel();
                    return;
                }
                if (!string.Equals(type, "signal", StringComparison.OrdinalIgnoreCase))
                {
                    return;
                }

                var signalType = root.TryGetProperty("signalType", out var signalTypeElement)
                    ? signalTypeElement.GetString()
                    : null;

                if (string.Equals(signalType, "description", StringComparison.OrdinalIgnoreCase)
                    && root.TryGetProperty("description", out var description))
                {
                    await HandleRemoteDescriptionAsync(description, cancellationToken).ConfigureAwait(false);
                }
                else if (string.Equals(signalType, "ice", StringComparison.OrdinalIgnoreCase)
                    && root.TryGetProperty("candidate", out var candidate))
                {
                    AddRemoteIceCandidate(candidate);
                }
            }
            catch (Exception ex)
            {
                AppLogger.Error("P2P", $"Signal frame islenirken hata: {ex.Message}");
            }
        }

        private async Task HandleRemoteDescriptionAsync(JsonElement description, CancellationToken cancellationToken)
        {
            if (_peerConnection is null) {
                return;
            }

            var typeText = description.GetProperty("type").GetString() ?? "offer";
            var sdp = description.GetProperty("sdp").GetString() ?? string.Empty;
            var remoteVideoSummary = SummarizeRemoteVideoSdp(sdp);
            if (_feature is "screen-video-track" or "camera-video-track")
            {
                AppLogger.Info(
                    "P2P",
                    $"P2P remote SDP video {_feature}/{_sessionId}: {remoteVideoSummary}; local={_localVideoFormatSummary}");
            }
            var remoteDescription = new RTCSessionDescriptionInit
            {
                type = string.Equals(typeText, "answer", StringComparison.OrdinalIgnoreCase) ? RTCSdpType.answer : RTCSdpType.offer,
                sdp = sdp,
            };

            var result = _peerConnection.setRemoteDescription(remoteDescription);
            if (result != SetDescriptionResultEnum.OK)
            {
                var diagnostic = _feature is "screen-video-track" or "camera-video-track"
                    ? $"Remote SDP kabul edilmedi: {result}. remoteVideo=[{remoteVideoSummary}] localVideo=[{_localVideoFormatSummary}]"
                    : $"Remote SDP kabul edilmedi: {result}";
                AppLogger.Warn("P2P", $"P2P SDP reject {_feature}/{_sessionId}: {diagnostic}");
                await SendSocketJsonAsync(new { type = "error", message = diagnostic }, cancellationToken).ConfigureAwait(false);
                return;
            }

            _remoteDescriptionReady = true;
            while (_pendingRemoteIce.TryDequeue(out var candidate)) _peerConnection.addIceCandidate(candidate);
            if (_peerConnection.signalingState == RTCSignalingState.have_remote_offer)
            {
                var answer = _peerConnection.createAnswer();
                await _peerConnection.setLocalDescription(answer).ConfigureAwait(false);
                if (_feature is "screen-video-track" or "camera-video-track")
                {
                    AppLogger.Info(
                        "P2P",
                        $"P2P answer hazir {_feature}/{_sessionId}: negotiated={_videoFormatNegotiated}, local={_localVideoFormatSummary}");
                }
                await SendSocketJsonAsync(new
                {
                    type = "signal",
                    signalType = "description",
                    description = new
                    {
                        type = "answer",
                        sdp = answer.sdp?.ToString() ?? string.Empty,
                    },
                }, cancellationToken).ConfigureAwait(false);
            }
        }

        private void AddRemoteIceCandidate(JsonElement candidate)
        {
            if (_peerConnection is null || candidate.ValueKind != JsonValueKind.Object)
            {
                return;
            }

            var init = new RTCIceCandidateInit
            {
                candidate = candidate.TryGetProperty("candidate", out var candidateText) ? candidateText.GetString() : null,
                sdpMid = candidate.TryGetProperty("sdpMid", out var sdpMid) ? sdpMid.GetString() : "0",
                sdpMLineIndex = candidate.TryGetProperty("sdpMLineIndex", out var index) && index.TryGetUInt16(out var parsedIndex)
                    ? parsedIndex
                    : (ushort)0,
                usernameFragment = candidate.TryGetProperty("usernameFragment", out var usernameFragment)
                    ? usernameFragment.GetString()
                    : null,
            };

            if (!string.IsNullOrWhiteSpace(init.candidate))
            {
                LogRemoteIceCandidate(init.candidate);
                if (_remoteDescriptionReady) _peerConnection.addIceCandidate(init);
                else if (_pendingRemoteIce.Count < 128) _pendingRemoteIce.Enqueue(init);
                else throw new InvalidOperationException("P2P ICE aday kuyrugu doldu.");
            }
        }

        private void LogLocalIceCandidate(RTCIceCandidate candidate)
        {
            var summary = SummarizeIceCandidate(candidate);
            if (!string.IsNullOrWhiteSpace(summary) && _loggedLocalIceCandidates.TryAdd(summary, 0))
            {
                AppLogger.Info("P2P", $"P2P ICE yerel aday {_feature}/{_sessionId}: {summary}");
            }
        }

        private void LogRemoteIceCandidate(string candidateText)
        {
            var summary = SummarizeIceCandidate(candidateText);
            if (!string.IsNullOrWhiteSpace(summary) && _loggedRemoteIceCandidates.TryAdd(summary, 0))
            {
                AppLogger.Info("P2P", $"P2P ICE karsi aday {_feature}/{_sessionId}: {summary}");
            }
        }

        private async Task HandleChannelMessageAsync(RTCDataChannel channel, string text, CancellationToken cancellationToken)
        {
            try
            {
                using var document = JsonDocument.Parse(text);
                var root = document.RootElement;
                var kind = root.TryGetProperty("kind", out var kindElement) ? kindElement.GetString() : null;
                switch (kind)
                {
                    case "start":
                        await StartFeatureAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "request-keyframe":
                        _videoEndpoint?.ForceKeyFrame();
                        break;
                    case "stop":
                        _runtimeStop.Cancel();
                        _mediaCts.Cancel();
                        StopAudioCaptures();
                        StopPhoneMicPlayback();
                        await _cameraCaptureService.StopLiveAsync().ConfigureAwait(false);
                        break;
                    case "input":
                        await ExecuteInputAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "process-icons-request":
                        await SendProcessIconsAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "file-upload-start":
                        await BeginFileUploadAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "file-upload-chunk":
                        await AppendFileUploadChunkAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "file-upload-complete":
                        await CompleteFileUploadAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "file-download-request":
                        await SendFileDownloadAsync(channel, root, cancellationToken).ConfigureAwait(false);
                        break;
                    case "phone-audio":
                        PlayPhoneAudioPacket(root);
                        break;
                }
            }
            catch (Exception exception)
            {
                await SendChannelJsonAsync(channel, new { kind = "error", message = exception.Message }, cancellationToken).ConfigureAwait(false);
            }
        }

        private async Task StartFeatureAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            await _mediaStartLock.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
            cancellationToken.ThrowIfCancellationRequested();
            _mediaCts.Cancel();
            if (_mediaTask is not null)
            {
                try { await _mediaTask.ConfigureAwait(false); }
                catch (OperationCanceledException) { }
            }
            _mediaCts.Dispose();
            _mediaCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            var mediaToken = _mediaCts.Token;

            var feature = root.TryGetProperty("feature", out var featureElement) ? featureElement.GetString() : _feature;
            var options = root.TryGetProperty("options", out var optionsElement)
                ? optionsElement.Clone()
                : JsonDocument.Parse("{}").RootElement.Clone();
            await SendChannelJsonAsync(channel, new { kind = "session-started", feature }, cancellationToken).ConfigureAwait(false);

            if (feature == "screen-live" || feature == "remote-control")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "PC ekran frame akisi basliyor." }, cancellationToken).ConfigureAwait(false);
                StartMediaTask(channel, () => StreamScreenFramesAsync(channel, options, mediaToken), cancellationToken);
            }
            else if (feature == "screen-video-track")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "PC ekran WebRTC video track akisi basliyor." }, cancellationToken).ConfigureAwait(false);
                StartMediaTask(channel, () => StreamScreenVideoTrackAsync(channel, options, mediaToken), cancellationToken);
            }
            else if (feature == "camera-live")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "PC kamera frame akisi basliyor." }, cancellationToken).ConfigureAwait(false);
                StartMediaTask(channel, () => StreamCameraFramesAsync(channel, options, mediaToken), cancellationToken);
            }
            else if (feature == "camera-video-track")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "PC kamera WebRTC video track akisi basliyor." }, cancellationToken).ConfigureAwait(false);
                StartMediaTask(channel, () => StreamCameraVideoTrackAsync(channel, options, mediaToken), cancellationToken);
            }
            else if (feature == "pc-audio")
            {
                StartLoopbackAudio(channel, cancellationToken);
            }
            else if (feature == "microphone-audio")
            {
                StartMicrophoneAudio(channel, options, cancellationToken);
            }
            else if (feature == "remote-input")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "P2P input kanali hazir." }, cancellationToken).ConfigureAwait(false);
            }
            else if (feature == "system-monitor")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "Canli sistem izleme basliyor." }, cancellationToken).ConfigureAwait(false);
                StartMediaTask(channel, () => StreamSystemInfoAsync(channel, mediaToken), cancellationToken);
            }
            else if (feature == "process-icons")
            {
                await SendChannelJsonAsync(channel, new { kind = "status", message = "P2P process ikon kanali hazir." }, cancellationToken).ConfigureAwait(false);
            }
            else if (feature == "phone-mic-to-pc")
            {
                StartPhoneMicPlayback(channel, options, cancellationToken);
            }
            }
            finally { _mediaStartLock.Release(); }
        }

        private void StartMediaTask(RTCDataChannel channel, Func<Task> mediaTask, CancellationToken cancellationToken)
        {
            _mediaTask = Task.Run(async () =>
            {
                try
                {
                    await mediaTask().ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    // Normal shutdown.
                }
                catch (Exception exception)
                {
                    AppLogger.Error("P2P", $"P2P medya akisi hata verdi: {_feature}/{_sessionId}", exception);
                    try { await SendChannelJsonAsync(channel, new
                    {
                        kind = "error",
                        message = $"P2P medya akisi hata verdi: {exception.Message}",
                    }, cancellationToken).ConfigureAwait(false); }
                    catch (Exception sendError) { AppLogger.Warn("P2P", $"Medya hata bildirimi iletilemedi: {sendError.Message}"); }
                }
            }, cancellationToken);
        }

        private async Task StreamScreenFramesAsync(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            var fps = ReadOptionalInt(options, "fps", 30).Clamp(1, 60);
            var maxWidth = ReadOptionalInt(options, "maxWidth", 0);
            var maxHeight = ReadOptionalInt(options, "maxHeight", 0);
            var baseQuality = ReadOptionalInt(options, "quality", 58).Clamp(35, 90);
            var delayMs = Math.Max(1, 1000 / fps);

            while (!cancellationToken.IsCancellationRequested && channel.IsOpened)
            {
                if (ShouldDropLiveFrame(channel))
                {
                    await Task.Delay(LiveFrameBackpressureDelayMs, cancellationToken).ConfigureAwait(false);
                    continue;
                }

                var quality = AdjustAdaptiveQuality(channel, baseQuality);
                var stopwatch = System.Diagnostics.Stopwatch.StartNew();
                var frame = CaptureScreenFrame(maxWidth, maxHeight, quality);
                await SendLiveFrameAsync(channel, frame.Bytes, new
                {
                    source = "screen",
                    frameIndex = Interlocked.Increment(ref _liveFrameSequence),
                    frame.Width,
                    frame.Height,
                    contentType = "image/jpeg",
                    createdAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                }, cancellationToken).ConfigureAwait(false);
                stopwatch.Stop();

                var remainingDelay = Math.Max(0, delayMs - (int)stopwatch.ElapsedMilliseconds);
                await Task.Delay(remainingDelay, cancellationToken).ConfigureAwait(false);
            }
        }

        private async Task StreamCameraFramesAsync(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            var baseQuality = ReadOptionalInt(options, "quality", 72).Clamp(35, 90);
            var baseRequest = new CameraCaptureRequest(
                CameraId: ReadOptionalString(options, "cameraId") ?? string.Empty,
                LiveMode: CameraLiveMode.Session,
                MaxWidth: ReadOptionalInt(options, "maxWidth", 1280),
                MaxHeight: ReadOptionalInt(options, "maxHeight", 720),
                JpegQuality: baseQuality);
            var fps = ReadOptionalInt(options, "fps", 30).Clamp(1, 60);
            var delayMs = Math.Max(1, 1000 / fps);

            await _cameraCaptureService.StartLiveAsync(baseRequest).ConfigureAwait(false);
            try
            {
                while (!cancellationToken.IsCancellationRequested && channel.IsOpened)
                {
                    if (ShouldDropLiveFrame(channel))
                    {
                        await Task.Delay(LiveFrameBackpressureDelayMs, cancellationToken).ConfigureAwait(false);
                        continue;
                    }

                    var stopwatch = System.Diagnostics.Stopwatch.StartNew();
                    var request = baseRequest with { JpegQuality = AdjustAdaptiveQuality(channel, baseQuality) };
                    var frame = await _cameraCaptureService.CaptureLiveFrameAsync(request).ConfigureAwait(false);
                    await SendLiveFrameAsync(channel, frame.Bytes, new
                    {
                        source = "camera",
                        frameIndex = Interlocked.Increment(ref _liveFrameSequence),
                        frame.Width,
                        frame.Height,
                        frame.CameraId,
                        frame.CameraName,
                        contentType = "image/jpeg",
                        createdAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                    }, cancellationToken).ConfigureAwait(false);
                    stopwatch.Stop();

                    var remainingDelay = Math.Max(0, delayMs - (int)stopwatch.ElapsedMilliseconds);
                    await Task.Delay(remainingDelay, cancellationToken).ConfigureAwait(false);
                }
            }
            finally
            {
                await _cameraCaptureService.StopLiveAsync().ConfigureAwait(false);
            }
        }

        private async Task StreamScreenVideoTrackAsync(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            var endpoint = _videoEndpoint ?? throw new InvalidOperationException("Video track encoder hazir degil.");
            var fps = ReadOptionalInt(options, "fps", 30).Clamp(1, 60);
            var maxWidth = ReadOptionalInt(options, "maxWidth", 0);
            var maxHeight = ReadOptionalInt(options, "maxHeight", 0);
            var delayMs = Math.Max(1, 1000 / fps);
            var durationMs = (uint)delayMs;

            await EnsureVideoTrackReadyAsync(channel, cancellationToken).ConfigureAwait(false);
            // One independent I420 frame may be captured while the previous one is encoded.
            // Capture owns the reusable GDI bitmaps; encoding owns only its byte array.
            Task<RawVideoFrame> CaptureNext() => Task.Run(() =>
            {
                cancellationToken.ThrowIfCancellationRequested();
                var timer = System.Diagnostics.Stopwatch.StartNew();
                var next = CaptureScreenRawFrame(maxWidth, maxHeight);
                _lastCaptureMs = timer.Elapsed.TotalMilliseconds;
                return next;
            }, cancellationToken);
            var pendingCapture = CaptureNext();
            try
            {
            while (!cancellationToken.IsCancellationRequested && channel.IsOpened)
            {
                var queuedFrames = Interlocked.Read(ref _rawVideoFramesSubmitted) - Interlocked.Read(ref _encodedVideoSamplesSent);
                if (queuedFrames >= VideoTrackQueueHardLimit)
                {
                    await Task.Delay(LiveFrameBackpressureDelayMs * 2, cancellationToken).ConfigureAwait(false);
                    continue;
                }
                if (queuedFrames >= VideoTrackQueueSoftLimit)
                {
                    await Task.Delay(LiveFrameBackpressureDelayMs, cancellationToken).ConfigureAwait(false);
                }

                var stopwatch = System.Diagnostics.Stopwatch.StartNew();
                var frame = await pendingCapture.ConfigureAwait(false);
                pendingCapture = CaptureNext();
                await SubmitVideoRawSampleAsync(channel, endpoint, durationMs, frame, cancellationToken).ConfigureAwait(false);
                stopwatch.Stop();

                var remainingDelay = Math.Max(0, delayMs - (int)stopwatch.ElapsedMilliseconds);
                await Task.Delay(remainingDelay, cancellationToken).ConfigureAwait(false);
            }
            }
            finally
            {
                // Dispose cannot release the capture bitmap until the last in-flight copy finishes.
                try { await pendingCapture.ConfigureAwait(false); }
                catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { }
            }
        }

        private async Task StreamCameraVideoTrackAsync(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            var endpoint = _videoEndpoint ?? throw new InvalidOperationException("Video track encoder hazir degil.");
            var request = new CameraCaptureRequest(
                CameraId: ReadOptionalString(options, "cameraId") ?? string.Empty,
                LiveMode: CameraLiveMode.Session,
                MaxWidth: ReadOptionalInt(options, "maxWidth", 1280),
                MaxHeight: ReadOptionalInt(options, "maxHeight", 720),
                JpegQuality: ReadOptionalInt(options, "quality", 72).Clamp(35, 90));
            var fps = ReadOptionalInt(options, "fps", 30).Clamp(1, 60);
            var delayMs = Math.Max(1, 1000 / fps);
            var durationMs = (uint)delayMs;

            await EnsureVideoTrackReadyAsync(channel, cancellationToken).ConfigureAwait(false);
            await _cameraCaptureService.StartLiveAsync(request).ConfigureAwait(false);
            try
            {
                while (!cancellationToken.IsCancellationRequested && channel.IsOpened)
                {
                    var queuedFrames = Interlocked.Read(ref _rawVideoFramesSubmitted) - Interlocked.Read(ref _encodedVideoSamplesSent);
                    if (queuedFrames > 5)
                    {
                        await Task.Delay(LiveFrameBackpressureDelayMs, cancellationToken).ConfigureAwait(false);
                        continue;
                    }

                    var stopwatch = System.Diagnostics.Stopwatch.StartNew();
                    var frame = await _cameraCaptureService.CaptureLiveFrameAsync(request).ConfigureAwait(false);
                    var rawFrame = DecodeJpegToRawI420Frame(frame.Bytes, request.MaxWidth, request.MaxHeight);
                    _lastCaptureMs = stopwatch.Elapsed.TotalMilliseconds;
                    await SubmitVideoRawSampleAsync(channel, endpoint, durationMs, rawFrame, cancellationToken).ConfigureAwait(false);
                    stopwatch.Stop();

                    var remainingDelay = Math.Max(0, delayMs - (int)stopwatch.ElapsedMilliseconds);
                    await Task.Delay(remainingDelay, cancellationToken).ConfigureAwait(false);
                }
            }
            finally
            {
                await _cameraCaptureService.StopLiveAsync().ConfigureAwait(false);
            }
        }

        private async Task EnsureVideoTrackReadyAsync(RTCDataChannel channel, CancellationToken cancellationToken)
        {
            var endpoint = _videoEndpoint ?? throw new InvalidOperationException("Video track encoder hazir degil.");
            await SendChannelJsonAsync(channel, new
            {
                kind = "status",
                message = "P2P video codec pazarligi bekleniyor.",
            }, cancellationToken).ConfigureAwait(false);

            IReadOnlyList<VideoFormat> formats;
            try
            {
                formats = await _videoFormatsNegotiated.Task
                    .WaitAsync(TimeSpan.FromSeconds(15), cancellationToken)
                    .ConfigureAwait(false);
            }
            catch (TimeoutException)
            {
                throw new InvalidOperationException($"P2P video codec pazarligi tamamlanmadi. local={_localVideoFormatSummary}");
            }

            if (formats.Count == 0 || !_videoFormatNegotiated)
            {
                throw new InvalidOperationException($"P2P video codec uyusmadi. local={_localVideoFormatSummary}");
            }

            if (!_videoEndpointStarted)
            {
                await endpoint.StartVideo().ConfigureAwait(false);
                _videoEndpointStarted = true;
                _videoTrackStartTicks = Environment.TickCount64;
                _lastKeyFrameForceTicks = 0;
                await SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = $"P2P video encoder basladi: {DescribeVideoFormats(formats)}",
                }, cancellationToken).ConfigureAwait(false);
            }
        }

        private void TryForcePeriodicKeyFrame(Vp8NetVideoEncoderEndPoint endpoint)
        {
            var now = Environment.TickCount64;
            var sinceStart = now - _videoTrackStartTicks;
            var sinceLastForce = now - _lastKeyFrameForceTicks;
            // Force a keyframe every ~800ms during the first 10s (initial sync), then every ~4s afterwards.
            var interval = sinceStart < 10000 ? 800 : 4000;
            if (sinceLastForce < interval)
            {
                return;
            }
            _lastKeyFrameForceTicks = now;

            try
            {
                endpoint.ForceKeyFrame();
            }
            catch
            {
                // ForceKeyFrame is best-effort; SIPSorcery version may not expose it.
            }
        }

        private async Task SubmitVideoRawSampleAsync(
            RTCDataChannel channel,
            Vp8NetVideoEncoderEndPoint endpoint,
            uint durationMs,
            RawVideoFrame frame,
            CancellationToken cancellationToken)
        {
            if (frame.Geometry is { } geometry && geometry != _lastVideoGeometry)
            {
                await SendChannelJsonAsync(channel, new
                {
                    kind = "video-geometry", geometry.SourceWidth, geometry.SourceHeight,
                    geometry.ContentWidth, geometry.ContentHeight, geometry.EncodedWidth, geometry.EncodedHeight,
                    geometry.CaptureX, geometry.CaptureY,
                }, cancellationToken).ConfigureAwait(false);
                _lastVideoGeometry = geometry;
            }
            TryForcePeriodicKeyFrame(endpoint);
            var rawCount = Interlocked.Increment(ref _rawVideoFramesSubmitted);
            var actualDuration = _frameClock.Next(Environment.TickCount64, durationMs);
            var encodeStarted = System.Diagnostics.Stopwatch.GetTimestamp();
            endpoint.ExternalVideoSourceRawSample(actualDuration, frame.Width, frame.Height, frame.Bytes, frame.PixelFormat);
            _lastEncodeMs = System.Diagnostics.Stopwatch.GetElapsedTime(encodeStarted).TotalMilliseconds;

            if (!_firstVideoRawStatusSent)
            {
                _firstVideoRawStatusSent = true;
                await SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = $"P2P video raw frame encoder'a verildi: {frame.Width}x{frame.Height}, {frame.Bytes.Length} byte {frame.PixelFormat}.",
                }, cancellationToken).ConfigureAwait(false);
            }

            var encodedCount = Interlocked.Read(ref _encodedVideoSamplesSent);
            if (encodedCount > 0 && !_firstVideoEncodedStatusSent)
            {
                _firstVideoEncodedStatusSent = true;
                await SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = $"P2P video encoded sample cikti: {encodedCount}.",
                }, cancellationToken).ConfigureAwait(false);
            }
            else if (rawCount >= 30 && encodedCount == 0 && !_videoNoEncodedStatusSent)
            {
                _videoNoEncodedStatusSent = true;
                var sourceError = string.IsNullOrWhiteSpace(_lastVideoSourceError) ? "kaynak hatasi yok" : _lastVideoSourceError;
                await SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = $"P2P video raw frame var ama VP8 encoded sample cikmadi. raw={rawCount}, hata={sourceError}.",
                }, cancellationToken).ConfigureAwait(false);
            }

            var now = Environment.TickCount64;
            if (_lastVideoTrackStatsTicks == 0)
            {
                _lastVideoTrackStatsTicks = now;
                _lastVideoTrackStatsEncodedCount = encodedCount;
                _lastVideoTrackStatsRawCount = rawCount;
                _lastStatsVideoBytes = Interlocked.Read(ref _encodedVideoBytes);
                return;
            }

            var elapsed = now - _lastVideoTrackStatsTicks;
            if (elapsed >= 3000)
            {
                var rawDelta = rawCount - _lastVideoTrackStatsRawCount;
                var encodedDelta = encodedCount - _lastVideoTrackStatsEncodedCount;
                var encodedFps = elapsed > 0 ? encodedDelta * 1000.0 / elapsed : 0.0;
                var rawFps = elapsed > 0 ? rawDelta * 1000.0 / elapsed : 0.0;
                var videoBytes = Interlocked.Read(ref _encodedVideoBytes);
                var payloadKbps = (videoBytes - _lastStatsVideoBytes) * 8.0 / elapsed;
                _lastStatsVideoBytes = videoBytes;
                _lastVideoTrackStatsTicks = now;
                _lastVideoTrackStatsEncodedCount = encodedCount;
                _lastVideoTrackStatsRawCount = rawCount;
                await SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = $"P2P video akis: raw {rawFps:F1} FPS, encoded {encodedFps:F1} FPS, toplam encoded={encodedCount}; yakalama/donusum {_lastCaptureMs:F1} ms, kodlama {_lastEncodeMs - _lastTransportMs:F1} ms, RTP gonderim {_lastTransportMs:F1} ms, video payload {payloadKbps:F0} kbit/sn, son sample {_lastEncodedBytes} byte.",
                }, cancellationToken).ConfigureAwait(false);
            }
        }

        private async Task StreamSystemInfoAsync(RTCDataChannel channel, CancellationToken cancellationToken)
        {
            while (!cancellationToken.IsCancellationRequested && channel.IsOpened)
            {
                var result = await _systemInfoProvider(cancellationToken).ConfigureAwait(false);
                if (result.Success)
                {
                    await SendChannelJsonAsync(channel, new
                    {
                        kind = "system-info",
                        payload = result.Payload,
                    }, cancellationToken).ConfigureAwait(false);
                }
                else
                {
                    await SendChannelJsonAsync(channel, new
                    {
                        kind = "error",
                        message = result.Error ?? "Sistem bilgisi alinamadi.",
                    }, cancellationToken).ConfigureAwait(false);
                }

                await Task.Delay(TimeSpan.FromSeconds(1), cancellationToken).ConfigureAwait(false);
            }
        }

        private void StartLoopbackAudio(RTCDataChannel channel, CancellationToken cancellationToken)
        {
            StopAudioCaptures();
            var capture = new WasapiLoopbackCapture();
            _loopbackCapture = capture;
            capture.DataAvailable += (_, args) =>
            {
                try
                {
                    var waveFormat = capture.WaveFormat;
                    var pcm = ConvertToMonoPcm16(args.Buffer, args.BytesRecorded, waveFormat);
                    if (pcm.Length == 0)
                    {
                        return;
                    }

                    _ = SendChannelJsonNoThrowAsync(channel, new
                    {
                        kind = "audio",
                        source = "pc",
                        sampleRate = waveFormat.SampleRate,
                        channels = 1,
                        encoding = "pcm16",
                        base64Content = Convert.ToBase64String(pcm),
                    }, cancellationToken, "P2P PC ses paketi gonderilemedi.");
                }
                catch (Exception exception)
                {
                    AppLogger.Error("P2P", "P2P PC ses paketi gonderilemedi.", exception);
                }
            };
            capture.RecordingStopped += (_, args) =>
            {
                if (args.Exception is not null)
                {
                    AppLogger.Error("P2P", "P2P PC sesi yakalama durdu.", args.Exception);
                }
            };
            capture.StartRecording();
        }

        private void StartMicrophoneAudio(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            StopAudioCaptures();
            var deviceNumber = ReadOptionalInt(options, "microphoneDeviceNumber", -1);
            var capture = new WaveInEvent
            {
                WaveFormat = new WaveFormat(16000, 16, 1),
                BufferMilliseconds = 40,
                NumberOfBuffers = 3,
            };
            if (deviceNumber >= 0 && deviceNumber < WaveIn.DeviceCount)
            {
                capture.DeviceNumber = deviceNumber;
            }
            _microphoneCapture = capture;
            capture.DataAvailable += (_, args) =>
            {
                try
                {
                    var bytes = args.Buffer.Take(args.BytesRecorded).ToArray();
                    _ = SendChannelJsonNoThrowAsync(channel, new
                    {
                        kind = "audio",
                        source = "microphone",
                        sampleRate = 16000,
                        channels = 1,
                        encoding = "pcm16",
                        base64Content = Convert.ToBase64String(bytes),
                    }, cancellationToken, "P2P mikrofon ses paketi gonderilemedi.");
                }
                catch (Exception exception)
                {
                    AppLogger.Error("P2P", "P2P mikrofon ses paketi gonderilemedi.", exception);
                }
            };
            capture.RecordingStopped += (_, args) =>
            {
                if (args.Exception is not null)
                {
                    AppLogger.Error("P2P", "P2P mikrofon yakalama durdu.", args.Exception);
                }
            };
            capture.StartRecording();
            _ = SendChannelJsonAsync(channel, new
            {
                kind = "status",
                message = deviceNumber >= 0 ? $"Mikrofon cihazi secildi: {capture.DeviceNumber}" : "Varsayilan mikrofon dinleniyor.",
            }, cancellationToken);
        }

        private void StartPhoneMicPlayback(RTCDataChannel channel, JsonElement options, CancellationToken cancellationToken)
        {
            StopPhoneMicPlayback();
            _phoneMicPacketsReceived = 0;
            _phoneMicBytesReceived = 0;
            _lastPhoneMicStatusTicks = Environment.TickCount64;
            _ = SendChannelJsonAsync(channel, new
            {
                kind = "status",
                message = "Telefon mikrofonu PC cikisi hazirlaniyor.",
            }, cancellationToken);

            _phoneMicBuffer = new BufferedWaveProvider(new WaveFormat(16000, 16, 1))
            {
                BufferLength = 16000 * 2,
                DiscardOnBufferOverflow = true,
            };
            var outputDeviceId = ReadOptionalString(options, "audioOutputDeviceId");
            var outputDevice = AudioDeviceService.GetOutputDeviceById(outputDeviceId);
            try
            {
                _phoneMicOutput = outputDevice is not null
                    ? new WasapiOut(outputDevice, AudioClientShareMode.Shared, false, 90)
                    : new WasapiOut(AudioClientShareMode.Shared, 90);
                _phoneMicOutput.Init(_phoneMicBuffer);
                _phoneMicOutput.Play();
            }
            catch (Exception selectedDeviceException) when (outputDevice is not null)
            {
                AppLogger.Warn("P2P", $"Telefon mikrofonu secili cikis cihazinda baslatilamadi, varsayilana dusuluyor: {selectedDeviceException.Message}");
                _phoneMicOutput?.Dispose();
                _phoneMicOutput = new WasapiOut(AudioClientShareMode.Shared, 90);
                _phoneMicOutput.Init(_phoneMicBuffer);
                _phoneMicOutput.Play();
                outputDevice = null;
                _ = SendChannelJsonAsync(channel, new
                {
                    kind = "status",
                    message = "Secili PC cikisi kullanilamadi; telefon mikrofonu varsayilan cikisa aktariliyor.",
                }, cancellationToken);
            }
            _ = SendChannelJsonAsync(channel, new
            {
                kind = "status",
                message = outputDevice is null
                    ? "Telefon mikrofonu varsayilan PC cikisina aktarilmaya hazir."
                    : $"Telefon mikrofonu cikisi secildi: {outputDevice.FriendlyName}",
            }, cancellationToken);
        }

        private void PlayPhoneAudioPacket(JsonElement root)
        {
            var buffer = _phoneMicBuffer;
            if (buffer is null)
            {
                return;
            }

            var base64 = ReadOptionalString(root, "base64Content") ?? string.Empty;
            if (string.IsNullOrWhiteSpace(base64))
            {
                return;
            }

            byte[] bytes;
            try
            {
                bytes = Convert.FromBase64String(base64);
            }
            catch (FormatException exception)
            {
                AppLogger.Warn("P2P", $"Telefon mikrofonu paketi base64 cozulemedi: {exception.Message}");
                return;
            }

            if (buffer.BufferedBytes > buffer.BufferLength * 3 / 4)
            {
                buffer.ClearBuffer();
            }
            buffer.AddSamples(bytes, 0, bytes.Length);
            _phoneMicPacketsReceived++;
            _phoneMicBytesReceived += bytes.Length;

            var now = Environment.TickCount64;
            if (now - _lastPhoneMicStatusTicks >= 1000)
            {
                _lastPhoneMicStatusTicks = now;
                var channel = _dataChannel;
                if (channel is not null && channel.IsOpened)
                {
                    _ = SendChannelJsonAsync(channel, new
                    {
                        kind = "status",
                        message = $"Telefon mikrofonu paketleri aliniyor: {_phoneMicPacketsReceived} paket, {_phoneMicBytesReceived} byte, buffer {buffer.BufferedBytes}/{buffer.BufferLength}.",
                    }, _mediaCts.Token);
                }
            }
        }

        private void StopPhoneMicPlayback()
        {
            if (_phoneMicOutput is not null)
            {
                try { _phoneMicOutput.Stop(); } catch { }
                _phoneMicOutput.Dispose();
                _phoneMicOutput = null;
            }
            _phoneMicBuffer?.ClearBuffer();
            _phoneMicBuffer = null;
        }

        private void StopAudioCaptures()
        {
            if (_loopbackCapture is not null)
            {
                try { _loopbackCapture.StopRecording(); } catch { }
                _loopbackCapture.Dispose();
                _loopbackCapture = null;
            }
            if (_microphoneCapture is not null)
            {
                try { _microphoneCapture.StopRecording(); } catch { }
                _microphoneCapture.Dispose();
                _microphoneCapture = null;
            }
        }

        private async Task ExecuteInputAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var commandType = ReadOptionalString(root, "commandType") ?? string.Empty;
            if (commandType != "input-mouse" && commandType != "input-keyboard")
            {
                await SendChannelJsonAsync(channel, new { kind = "input-result", success = false, error = "Gecersiz input turu." }, cancellationToken).ConfigureAwait(false);
                return;
            }

            var payload = root.TryGetProperty("payload", out var payloadElement) ? payloadElement.Clone() : JsonDocument.Parse("{}").RootElement.Clone();
            var result = await _inputExecutor(commandType, payload, cancellationToken).ConfigureAwait(false);
            await SendChannelJsonAsync(channel, new
            {
                kind = "input-result",
                success = result.Success,
                error = result.Error,
                payload = result.Payload,
            }, cancellationToken).ConfigureAwait(false);
        }

        private async Task SendProcessIconsAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var requestId = ReadOptionalString(root, "requestId") ?? Guid.NewGuid().ToString("N");
            var result = _processIconsProvider(root);
            await SendChannelJsonAsync(channel, new
            {
                kind = "process-icons-result",
                requestId,
                success = result.Success,
                error = result.Error,
                payload = result.Payload,
            }, cancellationToken).ConfigureAwait(false);
        }

        private async Task BeginFileUploadAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var transferId = ReadOptionalString(root, "transferId") ?? Guid.NewGuid().ToString("N");
            var path = ReadOptionalString(root, "remotePath") ?? throw new InvalidOperationException("remotePath gerekli.");
            var expectedSha256 = ReadOptionalString(root, "sha256");
            var expectedSize = ReadOptionalLong(root, "size", -1);
            var directory = Path.GetDirectoryName(path);
            if (!string.IsNullOrWhiteSpace(directory))
            {
                Directory.CreateDirectory(directory);
            }

            var tempPath = $"{path}.p2p-{Guid.NewGuid():N}.tmp";
            if (_uploads.ContainsKey(transferId))
                throw new InvalidOperationException("P2P yukleme zaten acik.");
            _uploads[transferId] = new FileUploadState(path, tempPath, File.Create(tempPath), expectedSha256, expectedSize);
            await SendChannelJsonAsync(channel, new { kind = "file-upload-ready", transferId }, cancellationToken).ConfigureAwait(false);
        }

        private async Task AppendFileUploadChunkAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var transferId = ReadOptionalString(root, "transferId") ?? throw new InvalidOperationException("transferId gerekli.");
            if (!_uploads.TryGetValue(transferId, out var upload))
            {
                throw new InvalidOperationException("Aktif P2P yukleme bulunamadi.");
            }

            var base64 = ReadOptionalString(root, "base64Content") ?? string.Empty;
            var bytes = Convert.FromBase64String(base64);
            await upload.Stream.WriteAsync(bytes, cancellationToken).ConfigureAwait(false);
            upload.BytesWritten += bytes.Length;
        }

        private async Task CompleteFileUploadAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var transferId = ReadOptionalString(root, "transferId") ?? throw new InvalidOperationException("transferId gerekli.");
            if (!_uploads.Remove(transferId, out var upload))
            {
                throw new InvalidOperationException("Aktif P2P yukleme bulunamadi.");
            }

            try
            {
                await using (upload.Stream.ConfigureAwait(false))
                {
                    await upload.Stream.FlushAsync(cancellationToken).ConfigureAwait(false);
                }
                if (upload.ExpectedSize >= 0 && upload.BytesWritten != upload.ExpectedSize)
                {
                    throw new InvalidOperationException("P2P dosya boyutu eslesmedi.");
                }

                if (!string.IsNullOrWhiteSpace(upload.ExpectedSha256))
                {
                    var actualSha256 = await ComputeFileSha256Async(upload.TempPath, cancellationToken).ConfigureAwait(false);
                    if (!string.Equals(actualSha256, upload.ExpectedSha256, StringComparison.OrdinalIgnoreCase))
                    {
                        throw new InvalidOperationException("P2P dosya hash eslesmedi.");
                    }
                }

                cancellationToken.ThrowIfCancellationRequested();
                File.Move(upload.TempPath, upload.FinalPath, overwrite: true);
            }
            finally
            {
                upload.DeleteTemp();
            }

            await SendChannelJsonAsync(channel, new
            {
                kind = "file-upload-complete",
                transferId,
                success = true,
                path = upload.FinalPath,
                size = upload.BytesWritten,
            }, cancellationToken).ConfigureAwait(false);
        }

        private async Task SendFileDownloadAsync(RTCDataChannel channel, JsonElement root, CancellationToken cancellationToken)
        {
            var transferId = ReadOptionalString(root, "transferId") ?? Guid.NewGuid().ToString("N");
            var path = ReadOptionalString(root, "path") ?? throw new InvalidOperationException("path gerekli.");
            if (!File.Exists(path))
            {
                throw new FileNotFoundException("Dosya bulunamadi.", path);
            }

            var bytes = await File.ReadAllBytesAsync(path, cancellationToken).ConfigureAwait(false);
            await SendChunkedAsync(channel, "file-download", bytes, new
            {
                transferId,
                fileName = Path.GetFileName(path),
                size = bytes.LongLength,
                sha256 = Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant(),
            }, cancellationToken).ConfigureAwait(false);
        }

        private bool ShouldDropLiveFrame(RTCDataChannel channel)
        {
            var buffered = channel.bufferedAmount;
            if (buffered >= LiveFrameBufferedHardDropThresholdBytes)
            {
                var now = Environment.TickCount64;
                if (now - _lastLiveFrameDropLogTicks > 2500)
                {
                    _lastLiveFrameDropLogTicks = now;
                    AppLogger.Info(
                        "P2P",
                        $"P2P canli kuyrugu hard-drop esiginde: {_feature}/{_sessionId}, buffered={buffered / 1024} KB.");
                }
                return true;
            }

            return false;
        }

        private int AdjustAdaptiveQuality(RTCDataChannel channel, int baseQuality)
        {
            var buffered = channel.bufferedAmount;
            var now = Environment.TickCount64;
            if (now - _lastAdaptiveAdjustmentTicks < 400)
            {
                return Math.Max(AdaptiveQualityMin, baseQuality - _adaptiveQualityOffset);
            }
            _lastAdaptiveAdjustmentTicks = now;

            if (buffered >= LiveFrameBufferedSoftThresholdBytes)
            {
                _adaptiveQualityOffset = Math.Min(baseQuality - AdaptiveQualityMin, _adaptiveQualityOffset + AdaptiveQualityStep);
            }
            else if (buffered < LiveFrameBufferedSoftThresholdBytes / 3 && _adaptiveQualityOffset > 0)
            {
                _adaptiveQualityOffset = Math.Max(0, _adaptiveQualityOffset - AdaptiveQualityStep);
            }

            return Math.Max(AdaptiveQualityMin, baseQuality - _adaptiveQualityOffset);
        }

        private async Task SendChunkedAsync(
            RTCDataChannel channel,
            string kindPrefix,
            byte[] bytes,
            object metadata,
            CancellationToken cancellationToken)
        {
            var id = Guid.NewGuid().ToString("N");
            var totalChunks = Math.Max(1, (int)Math.Ceiling(bytes.Length / (double)MaxTextChunkBytes));
            await SendChannelJsonAsync(channel, new
            {
                kind = $"{kindPrefix}-start",
                id,
                totalChunks,
                size = bytes.Length,
                metadata,
            }, cancellationToken).ConfigureAwait(false);

            for (var index = 0; index < totalChunks; index++)
            {
                var offset = index * MaxTextChunkBytes;
                var length = Math.Min(MaxTextChunkBytes, bytes.Length - offset);
                var chunk = new byte[length];
                Buffer.BlockCopy(bytes, offset, chunk, 0, length);
                await SendChannelJsonAsync(channel, new
                {
                    kind = $"{kindPrefix}-chunk",
                    id,
                    index,
                    base64Content = Convert.ToBase64String(chunk),
                }, cancellationToken).ConfigureAwait(false);

                if (index % 16 == 15)
                {
                    await Task.Delay(1, cancellationToken).ConfigureAwait(false);
                }
            }
        }

        private async Task SendLiveFrameAsync(
            RTCDataChannel channel,
            byte[] bytes,
            object metadata,
            CancellationToken cancellationToken)
        {
            if (bytes.Length <= MaxBinaryFrameBytes)
            {
                await SendBinaryFrameAsync(channel, bytes, metadata, cancellationToken).ConfigureAwait(false);
            }
            else
            {
                await SendChunkedAsync(channel, "frame", bytes, metadata, cancellationToken).ConfigureAwait(false);
            }

            await MaybeSendLiveFrameStatsAsync(channel, cancellationToken).ConfigureAwait(false);
        }

        private async Task SendBinaryFrameAsync(
            RTCDataChannel channel,
            byte[] bytes,
            object metadata,
            CancellationToken cancellationToken)
        {
            var headerBytes = JsonSerializer.SerializeToUtf8Bytes(new
            {
                kind = "frame-binary-v2",
                size = bytes.Length,
                metadata,
            }, JsonOptions);
            var packet = new byte[8 + headerBytes.Length + bytes.Length];
            packet[0] = (byte)'U';
            packet[1] = (byte)'B';
            packet[2] = (byte)'J';
            packet[3] = (byte)'F';
            BinaryPrimitives.WriteInt32BigEndian(packet.AsSpan(4, 4), headerBytes.Length);
            Buffer.BlockCopy(headerBytes, 0, packet, 8, headerBytes.Length);
            Buffer.BlockCopy(bytes, 0, packet, 8 + headerBytes.Length, bytes.Length);

            await _channelSendLock.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                if (channel.IsOpened)
                {
                    channel.send(packet);
                }
            }
            finally
            {
                _channelSendLock.Release();
            }
        }

        private async Task MaybeSendLiveFrameStatsAsync(RTCDataChannel channel, CancellationToken cancellationToken)
        {
            var now = Environment.TickCount64;
            var sent = Interlocked.Read(ref _liveFrameSequence);
            if (_lastLiveFrameStatsTicks == 0)
            {
                _lastLiveFrameStatsTicks = now;
                _lastLiveFrameStatsCount = sent;
                return;
            }

            var elapsedMs = now - _lastLiveFrameStatsTicks;
            if (elapsedMs < 4000)
            {
                return;
            }

            var frames = sent - _lastLiveFrameStatsCount;
            var fps = elapsedMs > 0 ? frames * 1000.0 / elapsedMs : 0.0;
            _lastLiveFrameStatsTicks = now;
            _lastLiveFrameStatsCount = sent;
            await SendChannelJsonAsync(channel, new
            {
                kind = "status",
                message = $"P2P JPEG gonderim hizi: {fps:F1} FPS, kuyruk={channel.bufferedAmount / 1024} KB.",
            }, cancellationToken).ConfigureAwait(false);
        }

        private async Task SendSocketJsonAsync(object payload, CancellationToken cancellationToken)
        {
            var bytes = JsonSerializer.SerializeToUtf8Bytes(payload, JsonOptions);
            await _socketSendLock.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                if (_socket.State == WebSocketState.Open)
                {
                    await _socket.SendAsync(bytes, WebSocketMessageType.Text, true, cancellationToken).ConfigureAwait(false);
                }
            }
            finally
            {
                _socketSendLock.Release();
            }
        }

        private async Task SendChannelJsonAsync(RTCDataChannel channel, object payload, CancellationToken cancellationToken)
        {
            var json = JsonSerializer.Serialize(payload, JsonOptions);
            await _channelSendLock.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                if (channel.IsOpened)
                {
                    channel.send(json);
                }
            }
            finally
            {
                _channelSendLock.Release();
            }
        }

        private async Task SendChannelJsonNoThrowAsync(
            RTCDataChannel channel,
            object payload,
            CancellationToken cancellationToken,
            string logMessage)
        {
            try
            {
                await SendChannelJsonAsync(channel, payload, cancellationToken).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                // Normal shutdown.
            }
            catch (Exception exception)
            {
                AppLogger.Error("P2P", logMessage, exception);
            }
        }

        private static List<RTCIceServer> ParseIceServers(JsonElement payload)
        {
            var servers = new List<RTCIceServer>();
            if (payload.ValueKind == JsonValueKind.Object
                && payload.TryGetProperty("iceServers", out var iceServers)
                && iceServers.ValueKind == JsonValueKind.Array)
            {
                foreach (var server in iceServers.EnumerateArray())
                {
                    var username = ReadOptionalString(server, "username");
                    var credential = ReadOptionalString(server, "credential");
                    if (!server.TryGetProperty("urls", out var urls))
                    {
                        continue;
                    }

                    if (urls.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var url in urls.EnumerateArray())
                        {
                            var text = url.GetString();
                            if (!string.IsNullOrWhiteSpace(text))
                            {
                                servers.Add(new RTCIceServer { urls = text, username = username, credential = credential });
                            }
                        }
                    }
                    else if (urls.ValueKind == JsonValueKind.String)
                    {
                        var text = urls.GetString();
                        if (!string.IsNullOrWhiteSpace(text))
                        {
                            servers.Add(new RTCIceServer { urls = text, username = username, credential = credential });
                        }
                    }
                }
            }

            if (servers.Count == 0)
            {
                servers.Add(new RTCIceServer { urls = "stun:stun.l.google.com:19302" });
                servers.Add(new RTCIceServer { urls = "stun:stun.cloudflare.com:3478" });
            }

            return servers;
        }

        private static string SummarizeIceCandidate(RTCIceCandidate? candidate)
        {
            if (candidate is null)
            {
                return string.Empty;
            }

            var type = candidate.type.ToString();
            var protocol = candidate.protocol.ToString();
            var address = candidate.address ?? string.Empty;
            var port = candidate.port.ToString();
            if (string.IsNullOrWhiteSpace(address) && !string.IsNullOrWhiteSpace(candidate.candidate))
            {
                return SummarizeIceCandidate(candidate.candidate);
            }

            return $"{MapIceRoute(type, address)}/{protocol} {address}:{port}";
        }

        private static string DescribeVideoFormats(IEnumerable<VideoFormat> formats)
        {
            var values = formats
                .Select(format => $"{format.FormatID}:{format.FormatName}/{format.ClockRate}{(string.IsNullOrWhiteSpace(format.Parameters) ? string.Empty : $" fmtp={format.Parameters}")}")
                .Where(value => !string.IsNullOrWhiteSpace(value))
                .Take(8)
                .ToArray();
            return values.Length == 0 ? "-" : string.Join(" | ", values);
        }

        private static string SummarizeRemoteVideoSdp(string sdp)
        {
            if (string.IsNullOrWhiteSpace(sdp))
            {
                return "empty";
            }

            var lines = sdp.Replace("\r\n", "\n").Split('\n', StringSplitOptions.RemoveEmptyEntries);
            var videoStart = Array.FindIndex(lines, line => line.StartsWith("m=video ", StringComparison.OrdinalIgnoreCase));
            if (videoStart < 0)
            {
                return "m=video yok";
            }

            var videoEnd = Array.FindIndex(lines, videoStart + 1, line => line.StartsWith("m=", StringComparison.OrdinalIgnoreCase));
            if (videoEnd < 0)
            {
                videoEnd = lines.Length;
            }

            var videoLines = lines[videoStart..videoEnd];
            var mLine = videoLines.FirstOrDefault() ?? "m=video ?";
            var rtpMaps = videoLines
                .Where(line => line.StartsWith("a=rtpmap:", StringComparison.OrdinalIgnoreCase))
                .Take(12)
                .ToArray();
            var fmtps = videoLines
                .Where(line => line.StartsWith("a=fmtp:", StringComparison.OrdinalIgnoreCase))
                .Take(8)
                .ToArray();
            return $"{mLine}; rtpmap={string.Join(" | ", rtpMaps)}; fmtp={string.Join(" | ", fmtps)}";
        }

        private static string SummarizeIceCandidate(string? candidateText)
        {
            if (string.IsNullOrWhiteSpace(candidateText))
            {
                return string.Empty;
            }

            var parts = candidateText.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
            var typeIndex = Array.IndexOf(parts, "typ");
            var type = typeIndex >= 0 && typeIndex + 1 < parts.Length ? parts[typeIndex + 1] : "unknown";
            var protocol = parts.Length > 2 ? parts[2].ToLowerInvariant() : "?";
            var address = parts.Length > 4 ? parts[4] : "?";
            var port = parts.Length > 5 ? parts[5] : "?";
            return $"{MapIceRoute(type, address)}/{protocol} {address}:{port}";
        }

        private static string MapIceRoute(string type, string address)
        {
            if (string.Equals(type, "host", StringComparison.OrdinalIgnoreCase)
                && address.EndsWith(".local", StringComparison.OrdinalIgnoreCase))
            {
                return "host-mdns";
            }

            if (string.Equals(type, "host", StringComparison.OrdinalIgnoreCase))
            {
                return "host-lan";
            }

            if (string.Equals(type, "srflx", StringComparison.OrdinalIgnoreCase))
            {
                return "stun";
            }

            if (string.Equals(type, "relay", StringComparison.OrdinalIgnoreCase))
            {
                return "turn";
            }

            return type;
        }

        private ScreenFrame CaptureScreenFrame(int maxWidth, int maxHeight, int quality)
        {
            var bounds = Screen.AllScreens
                .Select(screen => screen.Bounds)
                .Aggregate(Rectangle.Union);

            var raw = AcquireReusableScreenBitmap(bounds.Width, bounds.Height);
            using (var graphics = Graphics.FromImage(raw))
            {
                graphics.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
            }

            var needsResize = maxWidth > 0 && maxHeight > 0 && (raw.Width > maxWidth || raw.Height > maxHeight);
            Bitmap target;
            var disposeTarget = false;
            if (needsResize)
            {
                var ratio = Math.Min(maxWidth / (double)raw.Width, maxHeight / (double)raw.Height);
                var w = Math.Max(1, (int)Math.Round(raw.Width * ratio, MidpointRounding.AwayFromZero));
                var h = Math.Max(1, (int)Math.Round(raw.Height * ratio, MidpointRounding.AwayFromZero));
                target = ResizeBitmap32Bpp(raw, w, h);
                disposeTarget = true;
            }
            else
            {
                target = raw;
            }

            try
            {
                using var output = new MemoryStream();
                var encoder = ImageCodecInfo.GetImageEncoders().First(codec => codec.FormatID == ImageFormat.Jpeg.Guid);
                using var encoderParameters = new EncoderParameters(1);
                encoderParameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
                target.Save(output, encoder, encoderParameters);
                return new ScreenFrame(output.ToArray(), target.Width, target.Height);
            }
            finally
            {
                if (disposeTarget)
                {
                    target.Dispose();
                }
            }
        }

        private RawVideoFrame CaptureScreenRawFrame(int maxWidth, int maxHeight)
        {
            var screens = Screen.AllScreens;
            if (screens.Length == 0) throw new InvalidOperationException("Yakalanacak ekran bulunamadi.");

            var bounds = screens
                .Select(screen => screen.Bounds)
                .Aggregate(Rectangle.Union);

            var raw = AcquireReusableScreenBitmap(bounds.Width, bounds.Height);
            using (var graphics = Graphics.FromImage(raw))
            {
                graphics.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
            }

            var geometry = VideoGeometry.Create(raw.Width, raw.Height, maxWidth, maxHeight, bounds.X, bounds.Y);
            if (geometry.EncodedWidth == raw.Width && geometry.EncodedHeight == raw.Height
                && geometry.ContentWidth == raw.Width && geometry.ContentHeight == raw.Height)
            {
                return BitmapToRawI420FrameFast(raw, raw.Width, raw.Height) with { Geometry = geometry };
            }

            if (_reusableEncodedBitmap is null || _reusableEncodedBitmap.Width != geometry.EncodedWidth
                || _reusableEncodedBitmap.Height != geometry.EncodedHeight)
            {
                _reusableEncodedBitmap?.Dispose();
                _reusableEncodedBitmap = new Bitmap(geometry.EncodedWidth, geometry.EncodedHeight, PixelFormat.Format32bppArgb);
            }
            DrawVideoContent(raw, _reusableEncodedBitmap, geometry);
            return BitmapToRawI420FrameFast(_reusableEncodedBitmap, geometry.EncodedWidth, geometry.EncodedHeight)
                with { Geometry = geometry };
        }

        private Bitmap AcquireReusableScreenBitmap(int width, int height)
        {
            if (_reusableScreenBitmap is not null
                && _reusableScreenBitmapWidth == width
                && _reusableScreenBitmapHeight == height)
            {
                return _reusableScreenBitmap;
            }

            _reusableScreenBitmap?.Dispose();
            _reusableScreenBitmap = new Bitmap(width, height, PixelFormat.Format32bppArgb);
            _reusableScreenBitmapWidth = width;
            _reusableScreenBitmapHeight = height;
            return _reusableScreenBitmap;
        }

        private static void DrawVideoContent(Bitmap source, Bitmap target, VideoGeometry geometry)
        {
            using var graphics = Graphics.FromImage(target);
            graphics.CompositingMode = CompositingMode.SourceCopy;
            graphics.Clear(Color.Black);
            graphics.InterpolationMode = InterpolationMode.HighQualityBilinear;
            graphics.PixelOffsetMode = PixelOffsetMode.HighQuality;
            graphics.DrawImage(source, new Rectangle(0, 0, geometry.ContentWidth, geometry.ContentHeight),
                0, 0, source.Width, source.Height, GraphicsUnit.Pixel);
        }

        private static Bitmap ResizeBitmap32Bpp(Bitmap source, int targetWidth, int targetHeight)
        {
            var resized = new Bitmap(targetWidth, targetHeight, PixelFormat.Format32bppArgb);
            using var graphics = Graphics.FromImage(resized);
            graphics.CompositingMode = CompositingMode.SourceCopy;
            graphics.CompositingQuality = CompositingQuality.HighSpeed;
            graphics.InterpolationMode = InterpolationMode.HighQualityBilinear;
            graphics.SmoothingMode = SmoothingMode.None;
            graphics.PixelOffsetMode = PixelOffsetMode.HighSpeed;
            graphics.DrawImage(source, 0, 0, targetWidth, targetHeight);
            return resized;
        }

        private static RawVideoFrame DecodeJpegToRawI420Frame(byte[] jpegBytes, int maxWidth, int maxHeight)
        {
            using var input = new MemoryStream(jpegBytes);
            using var source = new Bitmap(input);
            var geometry = VideoGeometry.Create(source.Width, source.Height, maxWidth, maxHeight);
            using var scaled = new Bitmap(geometry.EncodedWidth, geometry.EncodedHeight, PixelFormat.Format32bppArgb);
            DrawVideoContent(source, scaled, geometry);
            return BitmapToRawI420FrameFast(scaled, geometry.EncodedWidth, geometry.EncodedHeight) with { Geometry = geometry };
        }

        private static unsafe RawVideoFrame BitmapToRawI420FrameFast(Bitmap source, int width, int height)
        {
            byte[] output;

            var lockRect = new Rectangle(0, 0, width, height);
            var isDirect32Bpp = source.PixelFormat == PixelFormat.Format32bppArgb && source.Width == width && source.Height == height;
            var bitmap = isDirect32Bpp
                ? source
                : source.Clone(new Rectangle(0, 0, source.Width, source.Height), PixelFormat.Format32bppArgb);
            try
            {
                var data = bitmap.LockBits(lockRect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
                try
                {
                    output = BgraI420Converter.Convert(data.Scan0, data.Stride, width, height);
                }
                finally
                {
                    bitmap.UnlockBits(data);
                }
            }
            finally
            {
                if (!isDirect32Bpp)
                {
                    bitmap.Dispose();
                }
            }

            return new RawVideoFrame(output, width, height, VideoPixelFormatsEnum.I420);
        }

        private static byte[] ConvertToMonoPcm16(byte[] buffer, int bytesRecorded, WaveFormat waveFormat)
        {
            if (bytesRecorded <= 0)
            {
                return [];
            }

            if (waveFormat.Encoding == WaveFormatEncoding.IeeeFloat && waveFormat.BitsPerSample == 32)
            {
                var sampleCount = bytesRecorded / 4;
                var frameCount = sampleCount / waveFormat.Channels;
                var output = new byte[frameCount * 2];
                for (var frame = 0; frame < frameCount; frame++)
                {
                    double mixed = 0;
                    for (var channel = 0; channel < waveFormat.Channels; channel++)
                    {
                        var sampleIndex = (frame * waveFormat.Channels + channel) * 4;
                        mixed += BitConverter.ToSingle(buffer, sampleIndex);
                    }
                    mixed /= waveFormat.Channels;
                    var pcm = (short)Math.Clamp((int)Math.Round(mixed * short.MaxValue), short.MinValue, short.MaxValue);
                    BitConverter.GetBytes(pcm).CopyTo(output, frame * 2);
                }
                return output;
            }

            if (waveFormat.BitsPerSample == 16)
            {
                if (waveFormat.Channels == 1)
                {
                    return buffer.Take(bytesRecorded).ToArray();
                }

                var frameCount = bytesRecorded / (2 * waveFormat.Channels);
                var output = new byte[frameCount * 2];
                for (var frame = 0; frame < frameCount; frame++)
                {
                    var sum = 0;
                    for (var channel = 0; channel < waveFormat.Channels; channel++)
                    {
                        var offset = (frame * waveFormat.Channels + channel) * 2;
                        sum += BitConverter.ToInt16(buffer, offset);
                    }
                    var pcm = (short)(sum / waveFormat.Channels);
                    BitConverter.GetBytes(pcm).CopyTo(output, frame * 2);
                }
                return output;
            }

            return [];
        }

        private static string? ReadOptionalString(JsonElement payload, string propertyName)
        {
            return payload.ValueKind == JsonValueKind.Object
                && payload.TryGetProperty(propertyName, out var property)
                && property.ValueKind == JsonValueKind.String
                ? property.GetString()?.Trim()
                : null;
        }

        private static int ReadOptionalInt(JsonElement payload, string propertyName, int fallback)
        {
            return payload.ValueKind == JsonValueKind.Object
                && payload.TryGetProperty(propertyName, out var property)
                && property.TryGetInt32(out var value)
                ? value
                : fallback;
        }

        private static long ReadOptionalLong(JsonElement payload, string propertyName, long fallback)
        {
            return payload.ValueKind == JsonValueKind.Object
                && payload.TryGetProperty(propertyName, out var property)
                && property.TryGetInt64(out var value)
                ? value
                : fallback;
        }

        private static async Task<string> ComputeFileSha256Async(string path, CancellationToken cancellationToken)
        {
            await using var stream = File.OpenRead(path);
            var hash = await SHA256.HashDataAsync(stream, cancellationToken).ConfigureAwait(false);
            return Convert.ToHexString(hash).ToLowerInvariant();
        }

        private sealed record ScreenFrame(byte[] Bytes, int Width, int Height);

        private sealed record RawVideoFrame(byte[] Bytes, int Width, int Height, VideoPixelFormatsEnum PixelFormat)
        {
            public VideoGeometry? Geometry { get; init; }
        }

        private sealed class FileUploadState : IDisposable
        {
            public FileUploadState(string finalPath, string tempPath, FileStream stream, string? expectedSha256, long expectedSize)
            {
                FinalPath = finalPath;
                TempPath = tempPath;
                Stream = stream;
                ExpectedSha256 = expectedSha256;
                ExpectedSize = expectedSize;
            }

            public string FinalPath { get; }
            public string TempPath { get; }
            public FileStream Stream { get; }
            public string? ExpectedSha256 { get; }
            public long ExpectedSize { get; }
            public long BytesWritten { get; set; }

            public void Dispose()
            {
                Stream.Dispose();
                DeleteTemp();
            }

            public void DeleteTemp()
            {
                try
                {
                    if (File.Exists(TempPath))
                    {
                        File.Delete(TempPath);
                    }
                }
                catch
                {
                    // Best effort cleanup.
                }
            }
        }
    }
}

internal static class P2pNumberExtensions
{
    public static int Clamp(this int value, int min, int max) => Math.Clamp(value, min, max);
}
