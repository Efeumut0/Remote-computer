using System.Net.Http.Json;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.Json.Nodes;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Services.Reliability;

namespace PcRemoteAgent.Services;

public sealed class WorkerApiClient
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    private readonly HttpClient _httpClient;
    private readonly SemaphoreSlim _healthLock = new(1, 1);
    private string? _healthBaseUrl;
    private WorkerHealthProbeResult? _lastHealth;
    private long _healthCheckedAt;

    public WorkerApiClient(HttpClient httpClient)
    {
        _httpClient = httpClient;
    }

    public static string NormalizeBaseUrl(string value)
    {
        var normalized = value.Trim();
        if (string.IsNullOrWhiteSpace(normalized))
        {
            return string.Empty;
        }

        normalized = StripOuterQuotes(normalized);

        if (normalized.StartsWith("wss://", StringComparison.OrdinalIgnoreCase))
        {
            normalized = $"https://{normalized[6..]}";
        }
        else if (normalized.StartsWith("ws://", StringComparison.OrdinalIgnoreCase))
        {
            normalized = $"http://{normalized[5..]}";
        }
        else if (!normalized.StartsWith("http://", StringComparison.OrdinalIgnoreCase)
            && !normalized.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            normalized = $"https://{normalized}";
        }

        if (Uri.TryCreate(normalized, UriKind.Absolute, out var uri))
        {
            var builder = new UriBuilder(uri)
            {
                Query = string.Empty,
                Fragment = string.Empty,
            };

            if (builder.Path.Equals("/health", StringComparison.OrdinalIgnoreCase)
                || builder.Path.Equals("/api", StringComparison.OrdinalIgnoreCase)
                || builder.Path.Equals("/internal", StringComparison.OrdinalIgnoreCase)
                || builder.Path.StartsWith("/api/", StringComparison.OrdinalIgnoreCase)
                || builder.Path.StartsWith("/internal/", StringComparison.OrdinalIgnoreCase))
            {
                builder.Path = string.Empty;
            }

            normalized = builder.Uri.ToString();
        }

        return normalized.TrimEnd('/');
    }

    public async Task<RegisterPcResponse> RegisterPcAsync(AgentSettings settings, CancellationToken cancellationToken)
    {
        var registerUri = BuildUri(settings.WorkerBaseUrl, "/api/pc/register");
        var request = new RegisterPcRequest
        {
            MachineId = settings.MachineId,
            DeviceName = settings.DeviceName,
            Platform = settings.Platform,
            AppVersion = settings.AppVersion,
            AgentSecret = settings.AgentSecret,
        };

        using var response = await _httpClient.PostAsJsonAsync(
            registerUri,
            request,
            JsonOptions,
            cancellationToken);

        return await ReadJsonResponseAsync<RegisterPcResponse>(response, cancellationToken, "PC kaydi", registerUri);
    }

    public async Task<PairingCodeResponse> RefreshPairingCodeAsync(AgentSettings settings, CancellationToken cancellationToken)
    {
        var requestUri = BuildUri(settings.WorkerBaseUrl, "/api/pc/pairing-code");
        using var request = new HttpRequestMessage(HttpMethod.Post, requestUri);
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        return await ReadJsonResponseAsync<PairingCodeResponse>(response, cancellationToken, "Esleme kodu yenileme", requestUri);
    }

    public async Task<PairingCodeResponse> UnpairPcAsync(AgentSettings settings, CancellationToken cancellationToken)
    {
        var requestUri = BuildUri(settings.WorkerBaseUrl, "/api/pc/unpair");
        using var request = new HttpRequestMessage(HttpMethod.Post, requestUri);
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        return await ReadJsonResponseAsync<PairingCodeResponse>(response, cancellationToken, "Esleme kaldirma", requestUri);
    }

    public async Task<WorkerHealthProbeResult> ProbeHealthAsync(string workerBaseUrl, CancellationToken cancellationToken)
    {
        var healthUri = BuildUri(workerBaseUrl, "/health");
        await _healthLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (_lastHealth is not null && _healthBaseUrl == healthUri.AbsoluteUri
                && System.Diagnostics.Stopwatch.GetElapsedTime(_healthCheckedAt) < TimeSpan.FromMinutes(5))
                return _lastHealth;
            WorkerHealthProbeResult result;
            try
            {
                using var response = await _httpClient.GetAsync(healthUri, cancellationToken);
                var body = await response.Content.ReadAsStringAsync(cancellationToken);
                result = new WorkerHealthProbeResult((int)response.StatusCode, body, response.IsSuccessStatusCode);
            }
            catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { throw; }
            catch (Exception)
            {
                result = new WorkerHealthProbeResult(null, "Health probe failed.", false);
            }
            _healthBaseUrl = healthUri.AbsoluteUri;
            _healthCheckedAt = System.Diagnostics.Stopwatch.GetTimestamp();
            return _lastHealth = result;
        }
        finally
        {
            _healthLock.Release();
        }
    }

    public async Task DownloadAgentObjectToFileAsync(
        AgentSettings settings,
        string objectKey,
        string destinationPath,
        CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(
            HttpMethod.Get,
            BuildUri(settings.WorkerBaseUrl, $"/api/pc/files/object/{Uri.EscapeDataString(objectKey)}"));
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);

        using var response = await _httpClient.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            var body = await response.Content.ReadAsStringAsync(cancellationToken);
            throw CreateHttpException("Dosya indirme", request.RequestUri, response, body, "Dosya indirilemedi");
        }

        await using var sourceStream = await response.Content.ReadAsStreamAsync(cancellationToken);
        await AtomicFileImport.CopyAsync(sourceStream, destinationPath, response.Content.Headers.ContentLength, cancellationToken);
    }

    public async Task UploadAgentObjectAsync(
        AgentSettings settings,
        string objectKey,
        string sourcePath,
        string contentType,
        CancellationToken cancellationToken)
    {
        await using var sourceStream = File.OpenRead(sourcePath);
        using var request = new HttpRequestMessage(
            HttpMethod.Put,
            BuildUri(settings.WorkerBaseUrl, $"/api/pc/files/object/{Uri.EscapeDataString(objectKey)}"));
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);
        request.Content = new StreamContent(sourceStream);
        request.Content.Headers.ContentType = MediaTypeHeaderValue.Parse(contentType);

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            var body = await response.Content.ReadAsStringAsync(cancellationToken);
            throw CreateHttpException("Dosya yukleme", request.RequestUri, response, body, "Dosya yuklenemedi");
        }
    }

    public async Task UploadAgentObjectBytesAsync(
        AgentSettings settings,
        string objectKey,
        byte[] bytes,
        string contentType,
        CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(
            HttpMethod.Put,
            BuildUri(settings.WorkerBaseUrl, $"/api/pc/files/object/{Uri.EscapeDataString(objectKey)}"));
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);
        request.Content = new ByteArrayContent(bytes);
        request.Content.Headers.ContentType = MediaTypeHeaderValue.Parse(contentType);

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            var body = await response.Content.ReadAsStringAsync(cancellationToken);
            throw CreateHttpException("Dosya yukleme", request.RequestUri, response, body, "Dosya yuklenemedi");
        }
    }

    public async Task DeleteAgentObjectAsync(AgentSettings settings, string objectKey, CancellationToken cancellationToken)
    {
        using var request = new HttpRequestMessage(
            HttpMethod.Delete,
            BuildUri(settings.WorkerBaseUrl, $"/api/pc/files/object/{Uri.EscapeDataString(objectKey)}"));
        request.Headers.Add("x-pc-id", settings.PcId);
        request.Headers.Add("x-agent-secret", settings.AgentSecret);

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            var body = await response.Content.ReadAsStringAsync(cancellationToken);
            throw CreateHttpException("Dosya silme", request.RequestUri, response, body, "R2 nesnesi silinemedi");
        }
    }

    private static Uri BuildUri(string baseUrl, string path)
    {
        var normalized = NormalizeBaseUrl(baseUrl);
        if (string.IsNullOrWhiteSpace(normalized))
        {
            throw new InvalidOperationException("Cloudflare Worker URL henuz ayarlanmadi.");
        }

        return new Uri($"{normalized}{path}", UriKind.Absolute);
    }

    private static async Task<T> ReadJsonResponseAsync<T>(
        HttpResponseMessage response,
        CancellationToken cancellationToken,
        string operation,
        Uri requestUri)
    {
        var body = await response.Content.ReadAsStringAsync(cancellationToken);
        if (!response.IsSuccessStatusCode)
        {
            throw CreateHttpException(operation, requestUri, response, body, "Sunucu hatasi");
        }

        var payload = JsonSerializer.Deserialize<T>(body, JsonOptions);
        return payload ?? throw new InvalidOperationException("Sunucudan gecerli JSON donmedi.");
    }

    private static Exception CreateHttpException(
        string operation,
        Uri? requestUri,
        HttpResponseMessage response,
        string? body,
        string fallbackLabel)
    {
        var friendlyMessage = BuildFriendlyHttpError(response, body, fallbackLabel);
        var details = $"Operation={operation}; Status={(int)response.StatusCode}; Url={requestUri}; Body={NormalizeBody(body)}";
        AppLogger.Warn("WorkerApiClient", details);
        return new WorkerRequestException(
            operation,
            requestUri?.ToString() ?? string.Empty,
            (int)response.StatusCode,
            body ?? string.Empty,
            friendlyMessage);
    }

    private static string BuildFriendlyHttpError(HttpResponseMessage response, string? body, string fallbackLabel)
    {
        var statusCode = (int)response.StatusCode;
        var trimmed = body?.Trim() ?? string.Empty;
        var normalized = NormalizeBody(trimmed);
        var lower = normalized.ToLowerInvariant();

        if (lower.Contains("no such table")
            || lower.Contains("no such column")
            || lower.Contains("sqlite_error")
            || lower.Contains("d1_error"))
        {
            return "Worker D1 sema hatasi: veritabani tablolarinda veya kolonlarinda eksik olabilir. d1-tablolari-onar-yardimcisi.bat ile onarimi dene.";
        }

        if (lower.Contains("durable object")
            || lower.Contains("session_hub")
            || lower.Contains("agent session hub is unavailable"))
        {
            return "Worker yapilandirma hatasi: Durable Object/SESSION_HUB tarafinda eksik veya bozuk bir deploy olabilir.";
        }

        if (lower.Contains("\"error_code\":1101")
            || lower.Contains("error code: 1101")
            || lower.Contains("worker threw exception"))
        {
            return "Worker ic hatasi (1101): ayrintilar log dosyasina yazildi. Sorun D1, Durable Object veya Worker kodunda olabilir.";
        }

        if (statusCode is 401 or 403)
        {
            return "Yetki hatasi: pc kimligi veya agent secret gecersiz olabilir. Baglantiyi yeniden kur.";
        }

        if (statusCode == 404)
        {
            return "Kaynak bulunamadi: Worker URL, nesne yolu veya ilgili kayit eksik olabilir.";
        }

        if (!string.IsNullOrWhiteSpace(trimmed))
        {
            try
            {
                var parsed = JsonNode.Parse(trimmed)?.AsObject();
                var error = parsed?["error"]?.GetValue<string>();
                if (!string.IsNullOrWhiteSpace(error))
                {
                    return $"{error} ({statusCode})";
                }

                var title = parsed?["title"]?.GetValue<string>();
                if (!string.IsNullOrWhiteSpace(title))
                {
                    return $"{title} ({statusCode})";
                }
            }
            catch (JsonException)
            {
            }
        }

        if (statusCode >= 500)
        {
            return "Worker tarafinda sunucu hatasi var. Backend kurulumunu ve deploy adimlarini kontrol et.";
        }

        return string.IsNullOrWhiteSpace(normalized)
            ? $"{fallbackLabel}: {statusCode}"
            : normalized;
    }

    private static string NormalizeBody(string? body)
    {
        return string.Join(" ", (body ?? string.Empty).Split(default(string[]), StringSplitOptions.RemoveEmptyEntries));
    }

    private static string StripOuterQuotes(string value)
    {
        if (value.Length >= 2)
        {
            var first = value[0];
            var last = value[^1];
            if ((first == '"' && last == '"') || (first == '\'' && last == '\''))
            {
                return value[1..^1].Trim();
            }
        }

        return value;
    }
}

public sealed class WorkerRequestException : InvalidOperationException
{
    public WorkerRequestException(string operation, string requestUrl, int statusCode, string rawBody, string message)
        : base(message)
    {
        Operation = operation;
        RequestUrl = requestUrl;
        StatusCode = statusCode;
        RawBody = rawBody;
    }

    public string Operation { get; }
    public string RequestUrl { get; }
    public int StatusCode { get; }
    public string RawBody { get; }
}

public sealed record WorkerHealthProbeResult(int? StatusCode, string Body, bool IsHealthy);
