using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Diagnostics;
using System.Security.Cryptography;
using Microsoft.Win32;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Interop;
using PcRemoteAgent.Services.Reliability;

namespace PcRemoteAgent.Services;

public sealed class AgentRuntime : IAsyncDisposable
{
    private const int MaxWebSocketMessageBytes = 1024 * 1024;
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    private readonly AgentSettings _settings;
    private readonly SettingsStore _settingsStore;
    private readonly WorkerApiClient _workerApiClient;
    private readonly CommandExecutor _commandExecutor;
    private readonly ReconnectBackoff _reconnectBackoff = new();
    private readonly PersistedValue _persistedSettings;
    private readonly CommandExecutionJournal _commandJournal;
    private TimeSpan _lastSessionDuration;
    private readonly SemaphoreSlim _sendLock = new(1, 1);
    private readonly SemaphoreSlim _clipboardSyncLock = new(1, 1);
    private readonly CancellationTokenSource _shutdownCts = new();

    private Task? _runLoopTask;
    private ClientWebSocket? _socket;
    private CancellationTokenSource? _connectionCts;
    private bool _firstSocketEvent = true;
    private string? _plannedDisconnectEventType;
    private string? _lastClipboardText;
    private string? _lastClipboardSentText;
    private bool _clipboardBaselineCaptured;
    private bool _clipboardCheckQueued;
    private bool _clipboardDispatchPending;
    private bool _pendingClipboardCatchUp;
    private uint _lastClipboardSequenceNumber;

    public AgentRuntime(
        AgentSettings settings,
        SettingsStore settingsStore,
        WorkerApiClient workerApiClient,
        CommandExecutor commandExecutor)
    {
        _settings = settings;
        _settingsStore = settingsStore;
        _workerApiClient = workerApiClient;
        _commandExecutor = commandExecutor;
        _persistedSettings = new PersistedValue(SettingsFingerprint());
        _commandJournal = new CommandExecutionJournal(Path.Combine(
            Path.GetDirectoryName(settingsStore.SettingsPath)!, "command-journal-v1"));
        Snapshot = AgentRuntimeSnapshot.FromSettings(settings);
    }

    public event EventHandler<AgentRuntimeSnapshot>? StateChanged;

    public event EventHandler<string>? LogReceived;

    public AgentRuntimeSnapshot Snapshot { get; private set; }

    public void Start()
    {
        if (_runLoopTask is not null)
        {
            return;
        }

        CleanupLegacyAutoStartRegistration();
        Log($"Detayli log dosyasi hazir: {AppLogger.CurrentLogPath}");
        _runLoopTask = Task.Run(() => RunLoopAsync(_shutdownCts.Token));
    }

    public async Task SaveWorkerBaseUrlAsync(string workerBaseUrl)
    {
        _settings.WorkerBaseUrl = WorkerApiClient.NormalizeBaseUrl(workerBaseUrl);
        PersistSettings();
        UpdateSnapshot(statusText: string.IsNullOrWhiteSpace(_settings.WorkerBaseUrl) ? "Worker URL bekleniyor" : "Yeniden baglaniyor");
        await RestartConnectionAsync().ConfigureAwait(false);
    }

    public async Task RefreshPairingCodeAsync()
    {
        if (string.IsNullOrWhiteSpace(_settings.PcId) || string.IsNullOrWhiteSpace(_settings.AgentSecret))
        {
            throw new InvalidOperationException("Ajan henuz kayit olmadi.");
        }

        var response = await _workerApiClient.RefreshPairingCodeAsync(_settings, _shutdownCts.Token).ConfigureAwait(false);
        ApplyPcSummary(response.Pc);
        Log("Esleme kodu yenilendi.");
    }

    public async Task RemovePairingAsync()
    {
        if (string.IsNullOrWhiteSpace(_settings.PcId) || string.IsNullOrWhiteSpace(_settings.AgentSecret))
        {
            throw new InvalidOperationException("Ajan henuz kayit olmadi.");
        }

        var response = await _workerApiClient.UnpairPcAsync(_settings, _shutdownCts.Token).ConfigureAwait(false);
        ApplyPcSummary(response.Pc);
        Log("Esleme kaldirildi. Yeni esleme kodu hazir.");
    }

    public async Task NotifyPowerModeChangedAsync(PowerModes mode)
    {
        if (mode == PowerModes.Suspend)
        {
            await SendAgentEventAsync("sleep", new { source = "windows-power" }).ConfigureAwait(false);
            UpdateSnapshot(statusText: "Uyku moduna geciyor");
        }
        else if (mode == PowerModes.Resume)
        {
            await SendAgentEventAsync("wake", new { source = "windows-power" }).ConfigureAwait(false);
            UpdateSnapshot(statusText: "Uyku modundan dondu");
        }
    }

    public async Task PrepareForExitAsync(string reason)
    {
        var eventType = reason switch
        {
            "shutdown" => "shutdown",
            "logoff" => "logoff",
            _ => "agent-stop",
        };

        if (string.Equals(_plannedDisconnectEventType, eventType, StringComparison.OrdinalIgnoreCase))
        {
            return;
        }

        _plannedDisconnectEventType = eventType;

        try
        {
            using var timeoutCts = new CancellationTokenSource(TimeSpan.FromSeconds(3));
            await SendAgentEventAsync(eventType, new { source = reason }, timeoutCts.Token).ConfigureAwait(false);
        }
        catch
        {
            // Best-effort notification during app shutdown.
        }
    }

    public async Task ShutdownAsync()
    {
        if (string.IsNullOrWhiteSpace(_plannedDisconnectEventType))
        {
            await PrepareForExitAsync("agent-stop").ConfigureAwait(false);
        }

        _shutdownCts.Cancel();
        await CloseSocketAsync().ConfigureAwait(false);

        if (_runLoopTask is not null)
        {
            try
            {
                await _runLoopTask.ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                // Expected during shutdown.
            }
        }
    }

    public async ValueTask DisposeAsync()
    {
        await ShutdownAsync().ConfigureAwait(false);
        _sendLock.Dispose();
        _clipboardSyncLock.Dispose();
        _shutdownCts.Dispose();
    }

    private async Task RunLoopAsync(CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested)
        {
            if (string.IsNullOrWhiteSpace(_settings.WorkerBaseUrl))
            {
                UpdateSnapshot(statusText: "Worker URL bekleniyor", isConnected: false);
                await Task.Delay(TimeSpan.FromSeconds(3), cancellationToken).ConfigureAwait(false);
                continue;
            }

            var currentStage = "kayit";
            _lastSessionDuration = TimeSpan.Zero;
            try
            {
                UpdateSnapshot(statusText: "Kayit kontrol ediliyor", isConnected: false);
                Log("PC kayit istegi gonderiliyor.");
                var registration = await _workerApiClient.RegisterPcAsync(_settings, cancellationToken).ConfigureAwait(false);
                if (!registration.Ok)
                {
                    throw new InvalidOperationException("Worker kayit istegi basarisiz oldu.");
                }

                if (!string.IsNullOrWhiteSpace(registration.AgentSecret))
                {
                    _settings.AgentSecret = registration.AgentSecret;
                }

                ApplyPcSummary(registration.Pc);
                Log($"PC kaydi hazir: {_settings.PcId}");
                Log("Worker WebSocket adresi alindi.");

                currentStage = "websocket";
                await ConnectAndServeAsync(registration.WebsocketUrl, cancellationToken).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
            {
                break;
            }
            catch (Exception exception)
            {
                var transientClose = IsTransientWebSocketClose(exception);
                if (transientClose)
                {
                    AppLogger.Warn("AgentRuntime", $"Gecici WebSocket kopmasi ({currentStage}): {exception.Message}");
                }
                else
                {
                    AppLogger.Error("AgentRuntime", $"Baglanti dongusu {currentStage} adiminda hataya dustu.", exception);
                    await LogWorkerDiagnosticsAsync(exception, cancellationToken).ConfigureAwait(false);
                }
                var friendlyError = BuildConnectionErrorMessage(exception);
                UpdateSnapshot(statusText: transientClose ? "Baglanti tekrar deneniyor" : "Baglanti hatasi", isConnected: false, lastError: friendlyError);
                Log(transientClose ? $"Gecici baglanti kopmasi: {friendlyError}" : $"Baglanti sorunu: {friendlyError}");
            }
            // Normal close frames and exceptions share the same escalation policy.
            var retryDelay = _reconnectBackoff.NextDelay(_lastSessionDuration, Random.Shared.NextDouble());
            await Task.Delay(retryDelay, cancellationToken).ConfigureAwait(false);
        }
    }

    private async Task ConnectAndServeAsync(string websocketUrl, CancellationToken cancellationToken)
    {
        using var socket = new ClientWebSocket();
        socket.Options.KeepAliveInterval = TimeSpan.FromSeconds(20);
        socket.Options.SetRequestHeader("x-pc-id", _settings.PcId);
        socket.Options.SetRequestHeader("x-agent-secret", _settings.AgentSecret);

        using var connectionCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        _connectionCts = connectionCts;
        _socket = socket;
        long? connectedAt = null;

        try
        {
            UpdateSnapshot(statusText: "WebSocket baglaniyor", isConnected: false);
            await socket.ConnectAsync(new Uri(websocketUrl), cancellationToken).ConfigureAwait(false);
            connectedAt = Stopwatch.GetTimestamp();
            UpdateSnapshot(statusText: "Baglandi", isConnected: true, lastError: null);
            Log("Worker WebSocket baglantisi kuruldu.");

            await _commandJournal.RecoverAsync(CommandScope(), SendEnvelopeAsync, connectionCts.Token).ConfigureAwait(false);

            await SendAgentEventAsync(_firstSocketEvent ? "startup" : "manual-refresh", new
            {
                source = _firstSocketEvent ? "app-start" : "reconnect",
                deviceName = _settings.DeviceName,
            }).ConfigureAwait(false);
            _firstSocketEvent = false;
            await CaptureClipboardBaselineAsync().ConfigureAwait(false);
            await FlushPendingClipboardCatchUpAsync().ConfigureAwait(false);

            var receiveTask = ReceiveLoopAsync(socket, connectionCts.Token);
            var pingTask = PingLoopAsync(socket, connectionCts.Token);

            await Task.WhenAny(receiveTask, pingTask).ConfigureAwait(false);
            connectionCts.Cancel();

            try
            {
                await Task.WhenAll(receiveTask, pingTask).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                // Expected during reconnects.
            }
        }
        finally
        {
            // Freeze duration before diagnostics/retry waiting, which are not healthy uptime.
            _lastSessionDuration = connectedAt is long started ? Stopwatch.GetElapsedTime(started) : TimeSpan.Zero;
            connectionCts.Cancel();
            _socket = null;
            _connectionCts = null;
            _clipboardBaselineCaptured = false;
            _lastClipboardSequenceNumber = 0;
            UpdateSnapshot(statusText: "Baglanti kesildi", isConnected: false);
        }
    }

    public async Task HandleLocalClipboardChangedAsync()
    {
        _clipboardCheckQueued = true;
        if (!await _clipboardSyncLock.WaitAsync(0).ConfigureAwait(false))
        {
            return;
        }

        try
        {
            while (_clipboardCheckQueued)
            {
                _clipboardCheckQueued = false;
                await ProcessClipboardChangeCoreAsync().ConfigureAwait(false);
            }
        }
        finally
        {
            _clipboardSyncLock.Release();
        }
    }

    private async Task ProcessClipboardChangeCoreAsync()
    {
        var observedSequence = NativeMethods.GetClipboardSequenceNumber();
        var currentClipboard = await _commandExecutor.ReadClipboardTextAsync(_shutdownCts.Token).ConfigureAwait(false);
        var latestSequence = NativeMethods.GetClipboardSequenceNumber();
        var effectiveSequence = latestSequence != 0 ? latestSequence : observedSequence;

        if (_socket?.State != WebSocketState.Open)
        {
            _lastClipboardText = currentClipboard;
            _lastClipboardSequenceNumber = effectiveSequence;
            _clipboardBaselineCaptured = true;
            if (!string.Equals(currentClipboard, _lastClipboardSentText, StringComparison.Ordinal))
            {
                _pendingClipboardCatchUp = true;
            }
            return;
        }

        if (!_clipboardBaselineCaptured)
        {
            _lastClipboardText = currentClipboard;
            _lastClipboardSequenceNumber = effectiveSequence;
            _clipboardBaselineCaptured = true;
            return;
        }

        if (effectiveSequence != 0
            && effectiveSequence == _lastClipboardSequenceNumber
            && string.Equals(currentClipboard, _lastClipboardText, StringComparison.Ordinal))
        {
            if (!_clipboardDispatchPending)
            {
                return;
            }
        }

        _lastClipboardSequenceNumber = effectiveSequence;
        if (string.Equals(currentClipboard, _lastClipboardText, StringComparison.Ordinal) && !_clipboardDispatchPending)
        {
            return;
        }

        _lastClipboardText = currentClipboard;
        await DispatchClipboardSyncAsync(
            currentClipboard,
            $"Yerel clipboard degisikligi algilandi ({currentClipboard.Length} karakter).")
            .ConfigureAwait(false);

        if (NativeMethods.GetClipboardSequenceNumber() != effectiveSequence)
        {
            _clipboardCheckQueued = true;
        }
    }

    private async Task ReceiveLoopAsync(ClientWebSocket socket, CancellationToken cancellationToken)
    {
        var buffer = new byte[64 * 1024];
        while (!cancellationToken.IsCancellationRequested && socket.State == WebSocketState.Open)
        {
            using var stream = new MemoryStream();
            WebSocketReceiveResult result;

            do
            {
                result = await socket.ReceiveAsync(buffer, cancellationToken).ConfigureAwait(false);
                if (result.MessageType == WebSocketMessageType.Close)
                {
                    var closeStatus = result.CloseStatus?.ToString() ?? "n/a";
                    var closeDescription = string.IsNullOrWhiteSpace(result.CloseStatusDescription)
                        ? "aciklama yok"
                        : result.CloseStatusDescription;
                    Log($"Worker WebSocket kapatma cercevesi alindi: {closeStatus} - {closeDescription}");
                    await AcknowledgeCloseFrameAsync(socket, result).ConfigureAwait(false);
                    return;
                }

                if (stream.Length + result.Count > MaxWebSocketMessageBytes)
                {
                    throw new InvalidOperationException("Worker WebSocket mesaji boyut limiti asildi.");
                }

                stream.Write(buffer, 0, result.Count);
            }
            while (!result.EndOfMessage);

            var payloadText = Encoding.UTF8.GetString(stream.ToArray());
            await HandleServerMessageAsync(payloadText, cancellationToken).ConfigureAwait(false);
        }
    }

    private static async Task AcknowledgeCloseFrameAsync(ClientWebSocket socket, WebSocketReceiveResult result)
    {
        if (socket.State != WebSocketState.CloseReceived)
        {
            return;
        }

        try
        {
            await socket
                .CloseOutputAsync(
                    result.CloseStatus ?? WebSocketCloseStatus.NormalClosure,
                    result.CloseStatusDescription,
                    CancellationToken.None)
                .ConfigureAwait(false);
        }
        catch
        {
            // Best-effort close handshake acknowledgement.
        }
    }

    private async Task PingLoopAsync(ClientWebSocket socket, CancellationToken cancellationToken)
    {
        while (!cancellationToken.IsCancellationRequested && socket.State == WebSocketState.Open)
        {
            await Task.Delay(TimeSpan.FromSeconds(30), cancellationToken).ConfigureAwait(false);
            await SendEnvelopeAsync(new AgentEventEnvelope
            {
                Type = "ping",
                Payload = new { time = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() },
            }, cancellationToken).ConfigureAwait(false);
        }
    }

    private async Task HandleServerMessageAsync(string payloadText, CancellationToken cancellationToken)
    {
        try
        {
            using var document = JsonDocument.Parse(payloadText);
            if (!document.RootElement.TryGetProperty("type", out var typeProperty))
            {
                Log("Sunucudan tur bilgisi olmayan bir mesaj geldi.");
                return;
            }

            var messageType = typeProperty.GetString();
            if (string.Equals(messageType, "pong", StringComparison.OrdinalIgnoreCase))
            {
                return;
            }

            if (!string.Equals(messageType, "command", StringComparison.OrdinalIgnoreCase))
            {
                if (string.Equals(messageType, "error", StringComparison.OrdinalIgnoreCase))
                {
                    var serverMessage = document.RootElement.TryGetProperty("message", out var messageProperty)
                        ? messageProperty.GetString()
                        : payloadText;
                    Log($"Sunucudan hata mesaji geldi: {TruncateForLog(serverMessage ?? payloadText)}");
                    return;
                }

                Log($"Sunucudan bilgi mesaji geldi: {messageType}");
                return;
            }

            var command = document.RootElement.Deserialize<ReliableCommandMessage>(JsonOptions);
            if (command is null)
            {
                Log("Komut mesaji okunamadi.");
                return;
            }

            var scope = CommandScope();
            var result = await _commandJournal.ProcessAsync(scope, command,
                async token =>
                {
                    Log($"Komut alindi: {command.CommandType}");
                    var executed = await _commandExecutor.ExecuteAsync(command.CommandType, command.Payload, token).ConfigureAwait(false);
                    UpdateClipboardBaselineFromCommand(command.CommandType, command.Payload, executed.Success);
                    return executed;
                },
                async token =>
                {
                    if (!await SendEnvelopeAsync(command.CreateAcknowledgement(), token).ConfigureAwait(false))
                        throw new IOException("Command acknowledgement could not be sent.");
                }, cancellationToken).ConfigureAwait(false);
            if (await SendEnvelopeAsync(result, cancellationToken).ConfigureAwait(false))
                _commandJournal.MarkReported(scope, command.CommandId);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { throw; }
        catch (Exception)
        {
            // Never turn a send/journal failure into a new execution or overwrite a durable result.
            Log("Sunucu mesaji islenemedi; komut sonucu belirsizse otomatik tekrar engellendi.");
        }
    }

    private async Task CaptureClipboardBaselineAsync()
    {
        try
        {
            _lastClipboardText = await _commandExecutor.ReadClipboardTextAsync(_shutdownCts.Token).ConfigureAwait(false);
            _lastClipboardSequenceNumber = NativeMethods.GetClipboardSequenceNumber();
            _clipboardBaselineCaptured = true;
        }
        catch
        {
            _clipboardBaselineCaptured = false;
            _lastClipboardSequenceNumber = 0;
        }
    }

    private async Task FlushPendingClipboardCatchUpAsync()
    {
        if (!_pendingClipboardCatchUp
            || !_clipboardBaselineCaptured
            || _socket?.State != WebSocketState.Open)
        {
            return;
        }

        var clipboardText = _lastClipboardText ?? string.Empty;
        if (string.Equals(clipboardText, _lastClipboardSentText, StringComparison.Ordinal))
        {
            _pendingClipboardCatchUp = false;
            return;
        }

        await DispatchClipboardSyncAsync(
            clipboardText,
            $"Yerel clipboard baglanti sonrasi esitlendi ({clipboardText.Length} karakter).")
            .ConfigureAwait(false);
    }

    private void UpdateClipboardBaselineFromCommand(string commandType, JsonElement payload, bool wasSuccessful)
    {
        if (!wasSuccessful || !string.Equals(commandType, "clipboard-set", StringComparison.OrdinalIgnoreCase))
        {
            return;
        }

        if (payload.ValueKind != JsonValueKind.Object
            || !payload.TryGetProperty("text", out var textProperty)
            || textProperty.ValueKind != JsonValueKind.String)
        {
            return;
        }

        _lastClipboardText = textProperty.GetString() ?? string.Empty;
        _lastClipboardSentText = _lastClipboardText;
        _lastClipboardSequenceNumber = NativeMethods.GetClipboardSequenceNumber();
        _clipboardBaselineCaptured = true;
        _clipboardDispatchPending = false;
        _pendingClipboardCatchUp = false;
    }

    private async Task<bool> SendAgentEventAsync(string eventType, object payload, CancellationToken cancellationToken)
    {
        if (_socket is null || _socket.State != WebSocketState.Open)
        {
            return false;
        }

        return await SendEnvelopeAsync(new AgentEventEnvelope
        {
            Type = "agent-event",
            EventType = eventType,
            Payload = payload,
        }, cancellationToken).ConfigureAwait(false);
    }

    private Task<bool> SendAgentEventAsync(string eventType, object payload)
    {
        return SendAgentEventAsync(eventType, payload, _shutdownCts.Token);
    }

    private async Task DispatchClipboardSyncAsync(string clipboardText, string logMessage)
    {
        _clipboardDispatchPending = true;
        Log(logMessage);

        try
        {
            var wasSent = await SendAgentEventAsync("clipboard-sync", new
            {
                hasText = !string.IsNullOrEmpty(clipboardText),
                length = clipboardText.Length,
                changedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            }).ConfigureAwait(false);

            if (!wasSent)
            {
                _pendingClipboardCatchUp = true;
                return;
            }

            _lastClipboardSentText = clipboardText;
            _pendingClipboardCatchUp = false;
        }
        catch
        {
            _pendingClipboardCatchUp = true;
            throw;
        }
        finally
        {
            _clipboardDispatchPending = false;
        }
    }

    private async Task<bool> SendEnvelopeAsync(AgentEventEnvelope envelope, CancellationToken cancellationToken)
    {
        var socket = _socket;
        if (socket is null || socket.State != WebSocketState.Open)
        {
            return false;
        }

        var bytes = JsonSerializer.SerializeToUtf8Bytes(envelope, JsonOptions);
        await _sendLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (socket.State == WebSocketState.Open)
            {
                await socket.SendAsync(bytes, WebSocketMessageType.Text, true, cancellationToken).ConfigureAwait(false);
                return true;
            }

            return false;
        }
        finally
        {
            _sendLock.Release();
        }
    }

    private async Task RestartConnectionAsync()
    {
        _connectionCts?.Cancel();
        await CloseSocketAsync().ConfigureAwait(false);
    }

    private async Task CloseSocketAsync()
    {
        if (_socket is { State: WebSocketState.Open or WebSocketState.CloseReceived } socket)
        {
            try
            {
                await socket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Agent kapanisi", CancellationToken.None).ConfigureAwait(false);
            }
            catch
            {
                socket.Abort();
            }
        }
    }

    private void ApplyPcSummary(PcSummary summary)
    {
        _settings.PcId = summary.Id;
        _settings.PairingCode = summary.PairingCode;
        _settings.PairingCodeExpiresAt = summary.PairingCodeExpiresAt is null
            ? null
            : DateTimeOffset.FromUnixTimeMilliseconds(summary.PairingCodeExpiresAt.Value);
        PersistSettings();

        UpdateSnapshot(
            pairingCode: _settings.PairingCode,
            pairingCodeExpiresAt: _settings.PairingCodeExpiresAt,
            pcId: _settings.PcId,
            ownerPaired: summary.OwnerPaired);
    }

    private void PersistSettings()
    {
        _persistedSettings.SaveIfChanged(SettingsFingerprint(), () => _settingsStore.Save(_settings));
        Snapshot = Snapshot with
        {
            WorkerBaseUrl = _settings.WorkerBaseUrl,
            PcId = _settings.PcId,
            PairingCode = _settings.PairingCode,
            PairingCodeExpiresAt = _settings.PairingCodeExpiresAt,
            OwnerPaired = InferOwnerPaired(_settings),
        };
        StateChanged?.Invoke(this, Snapshot);
    }

    private string SettingsFingerprint() => Convert.ToHexString(
        SHA256.HashData(JsonSerializer.SerializeToUtf8Bytes(_settings, JsonOptions)));

    private string CommandScope() => JsonSerializer.Serialize(new[]
    {
        WorkerApiClient.NormalizeBaseUrl(_settings.WorkerBaseUrl), _settings.PcId,
    });

    private void UpdateSnapshot(
        string? statusText = null,
        bool? isConnected = null,
        string? lastError = null,
        string? pairingCode = null,
        DateTimeOffset? pairingCodeExpiresAt = null,
        string? pcId = null,
        bool? ownerPaired = null)
    {
        Snapshot = Snapshot with
        {
            StatusText = statusText ?? Snapshot.StatusText,
            IsConnected = isConnected ?? Snapshot.IsConnected,
            LastError = lastError ?? Snapshot.LastError,
            PairingCode = pairingCode ?? Snapshot.PairingCode,
            PairingCodeExpiresAt = pairingCodeExpiresAt ?? Snapshot.PairingCodeExpiresAt,
            PcId = pcId ?? Snapshot.PcId,
            OwnerPaired = ownerPaired ?? Snapshot.OwnerPaired,
            WorkerBaseUrl = _settings.WorkerBaseUrl,
        };

        StateChanged?.Invoke(this, Snapshot);
    }

    private void Log(string message)
    {
        AppLogger.Info("AgentRuntime", message);
        LogReceived?.Invoke(this, $"{DateTime.Now:HH:mm:ss} {message}");
    }

    private void CleanupLegacyAutoStartRegistration()
    {
        const string runKeyPath = @"Software\Microsoft\Windows\CurrentVersion\Run";
        using var runKey = Registry.CurrentUser.OpenSubKey(runKeyPath, writable: true);
        runKey?.DeleteValue("UzaktanBildirimAgent", throwOnMissingValue: false);
    }

    private static bool InferOwnerPaired(AgentSettings settings)
    {
        return !string.IsNullOrWhiteSpace(settings.PcId) && string.IsNullOrWhiteSpace(settings.PairingCode);
    }

    private static string BuildConnectionErrorMessage(Exception exception)
    {
        var message = exception.Message;
        if (string.IsNullOrWhiteSpace(message))
        {
            return "Bilinmeyen baglanti hatasi";
        }

        if (exception is WorkerRequestException workerRequestException)
        {
            if (workerRequestException.StatusCode is 401 or 403)
            {
                return "Yetki hatasi: bu bilgisayar icin kayitli PC kimligi veya agent secret gecersiz olabilir.";
            }

            if (workerRequestException.StatusCode >= 500)
            {
                return $"{workerRequestException.Operation} sirasinda Worker tarafinda bir hata olustu. Ayrintilar log dosyasina yazildi.";
            }
        }

        if (message.Contains("no such table", StringComparison.OrdinalIgnoreCase)
            || message.Contains("no such column", StringComparison.OrdinalIgnoreCase))
        {
            return "Worker D1 semasi eksik veya eski gorunuyor. d1-tablolari-onar-yardimcisi.bat ile onarimi dene.";
        }

        if (message.Contains("Bilinen boyle bir ana bilgisayar yok", StringComparison.OrdinalIgnoreCase)
            || message.Contains("No such host is known", StringComparison.OrdinalIgnoreCase)
            || message.Contains("Name or service not known", StringComparison.OrdinalIgnoreCase))
        {
            return $"{message} - Worker URL alanina deploy ciktisindaki tam https://...workers.dev adresini aynen yapistir.";
        }

        if (message.Contains("closed the WebSocket connection without completing the close handshake", StringComparison.OrdinalIgnoreCase)
            || message.Contains("WebSocket connection without completing the close handshake", StringComparison.OrdinalIgnoreCase))
        {
            return "WebSocket baglantisi karsi tarafca aniden kapatildi. Bu genelde Worker yeniden baslarken, deploy olurken veya ag kisa sureligine koparken gorulur.";
        }

        return message;
    }

    private static bool IsTransientWebSocketClose(Exception exception)
    {
        var current = exception;
        while (current is not null)
        {
            var message = current.Message;
            if (message.Contains("closed the WebSocket connection without completing the close handshake", StringComparison.OrdinalIgnoreCase)
                || message.Contains("WebSocket connection without completing the close handshake", StringComparison.OrdinalIgnoreCase)
                || message.Contains("The remote party closed the WebSocket connection", StringComparison.OrdinalIgnoreCase))
            {
                return true;
            }

            current = current.InnerException;
        }

        return false;
    }

    private static string TruncateForLog(string value, int maxLength = 700)
    {
        var normalized = value.ReplaceLineEndings(" ").Trim();
        return normalized.Length <= maxLength ? normalized : $"{normalized[..maxLength]}...";
    }

    private async Task LogWorkerDiagnosticsAsync(Exception exception, CancellationToken cancellationToken)
    {
        try
        {
            if (!string.IsNullOrWhiteSpace(_settings.WorkerBaseUrl))
            {
                var probe = await _workerApiClient.ProbeHealthAsync(_settings.WorkerBaseUrl, cancellationToken).ConfigureAwait(false);
                AppLogger.Info(
                    "AgentRuntime",
                    $"Worker /health probe => Healthy={probe.IsHealthy}; Status={probe.StatusCode?.ToString() ?? "n/a"}");
            }

            if (exception is WorkerRequestException workerRequestException)
            {
                AppLogger.Warn(
                    "AgentRuntime",
                    $"Worker request failure => Operation={workerRequestException.Operation}; Status={workerRequestException.StatusCode}");
            }
        }
        catch (Exception diagnosticException)
        {
            AppLogger.Error("AgentRuntime", "Ek worker diagnostigi toplanamadi.", diagnosticException);
        }
    }
}

public sealed record AgentRuntimeSnapshot(
    string WorkerBaseUrl,
    string? PcId,
    string? PairingCode,
    DateTimeOffset? PairingCodeExpiresAt,
    bool OwnerPaired,
    bool IsConnected,
    string StatusText,
    string? LastError)
{
    public static AgentRuntimeSnapshot FromSettings(AgentSettings settings) => new(
        WorkerBaseUrl: settings.WorkerBaseUrl,
        PcId: settings.PcId,
        PairingCode: settings.PairingCode,
        PairingCodeExpiresAt: settings.PairingCodeExpiresAt,
        OwnerPaired: !string.IsNullOrWhiteSpace(settings.PcId) && string.IsNullOrWhiteSpace(settings.PairingCode),
        IsConnected: false,
        StatusText: "Hazirlaniyor",
        LastError: null);
}
