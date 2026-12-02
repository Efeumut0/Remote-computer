using System.Drawing;
using System.Drawing.Imaging;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Threading;
using Windows.Devices.Enumeration;
using Windows.Foundation;
using Windows.Graphics.Imaging;
using Windows.Media.Capture;
using Windows.Media;
using Windows.Media.MediaProperties;
using Windows.Storage.Streams;

namespace PcRemoteAgent.Services;

public sealed class CameraCaptureService
{
    private static readonly TimeSpan CameraOperationTimeout = TimeSpan.FromSeconds(6);
    private readonly Control _dispatcher;
    private readonly SemaphoreSlim _sessionGate = new(1, 1);

    private MediaCapture? _activeCapture;
    private string? _activeCameraId;
    private string? _activeCameraName;
    private string? _activeLiveMode;
    private int _activeMaxWidth;
    private int _activeMaxHeight;
    private int _activeJpegQuality;

    public CameraCaptureService(Control dispatcher)
    {
        _dispatcher = dispatcher;
    }

    public async Task<IReadOnlyList<CameraDeviceInfo>> ListDevicesAsync()
    {
        return await InvokeOnUiThreadAsync(async () =>
        {
            var devices = await DeviceInformation.FindAllAsync(DeviceClass.VideoCapture);
            return (IReadOnlyList<CameraDeviceInfo>)devices
                .Select(device => new CameraDeviceInfo(device.Id, string.IsNullOrWhiteSpace(device.Name) ? "Kamera" : device.Name))
                .ToArray();
        }).ConfigureAwait(false);
    }

    public async Task<CameraSessionInfo> StartLiveAsync(CameraCaptureRequest request)
    {
        await _sessionGate.WaitAsync().ConfigureAwait(false);
        try
        {
            return await InvokeOnUiThreadAsync(async () =>
            {
                var device = await ResolveDeviceAsync(request.CameraId).ConfigureAwait(false);
                if (request.LiveMode == CameraLiveMode.Session)
                {
                    await EnsureSessionAsync(device, request).ConfigureAwait(false);
                    return new CameraSessionInfo(device.Id, device.Name, request.LiveMode, true);
                }

                await DisposeActiveCaptureAsync().ConfigureAwait(false);
                _activeCameraId = device.Id;
                _activeCameraName = device.Name;
                _activeLiveMode = request.LiveMode.ToString().ToLowerInvariant();
                _activeMaxWidth = request.MaxWidth;
                _activeMaxHeight = request.MaxHeight;
                _activeJpegQuality = request.JpegQuality;
                return new CameraSessionInfo(device.Id, device.Name, request.LiveMode, false);
            }).ConfigureAwait(false);
        }
        catch (Exception exception)
        {
            throw new InvalidOperationException(MapCameraError(exception), exception);
        }
        finally
        {
            _sessionGate.Release();
        }
    }

    public async Task<CameraFrameResult> CaptureLiveFrameAsync(CameraCaptureRequest request)
    {
        await _sessionGate.WaitAsync().ConfigureAwait(false);
        try
        {
            return await InvokeOnUiThreadAsync(async () =>
            {
                var device = await ResolveDeviceAsync(request.CameraId).ConfigureAwait(false);
                if (request.LiveMode == CameraLiveMode.Session)
                {
                    await EnsureSessionAsync(device, request).ConfigureAwait(false);
                    try
                    {
                        return await CaptureFrameFromCaptureAsync(_activeCapture!, device.Name, request).ConfigureAwait(false);
                    }
                    catch
                    {
                        await DisposeActiveCaptureAsync().ConfigureAwait(false);
                        throw;
                    }
                }

                await DisposeActiveCaptureAsync().ConfigureAwait(false);
                var tempCapture = await CreateCaptureAsync(device.Id, request).ConfigureAwait(false);
                try
                {
                    return await CaptureFrameFromCaptureAsync(tempCapture, device.Name, request).ConfigureAwait(false);
                }
                finally
                {
                    await DisposeCaptureAsync(tempCapture).ConfigureAwait(false);
                }
            }).ConfigureAwait(false);
        }
        catch (Exception exception)
        {
            throw new InvalidOperationException(MapCameraError(exception), exception);
        }
        finally
        {
            _sessionGate.Release();
        }
    }

    public async Task<CameraFrameResult> CaptureSnapshotAsync(CameraCaptureRequest request)
    {
        await _sessionGate.WaitAsync().ConfigureAwait(false);
        try
        {
            return await InvokeOnUiThreadAsync(async () =>
            {
                var device = await ResolveDeviceAsync(request.CameraId).ConfigureAwait(false);
                if (_activeCapture is not null
                    && string.Equals(_activeCameraId, device.Id, StringComparison.Ordinal)
                    && string.Equals(_activeLiveMode, CameraLiveMode.Session.ToString().ToLowerInvariant(), StringComparison.Ordinal))
                {
                    try
                    {
                        return await CaptureFrameFromCaptureAsync(_activeCapture, device.Name, request).ConfigureAwait(false);
                    }
                    catch
                    {
                        await DisposeActiveCaptureAsync().ConfigureAwait(false);
                        throw;
                    }
                }

                var tempCapture = await CreateCaptureAsync(device.Id, request).ConfigureAwait(false);
                try
                {
                    return await CaptureFrameFromCaptureAsync(tempCapture, device.Name, request).ConfigureAwait(false);
                }
                finally
                {
                    await DisposeCaptureAsync(tempCapture).ConfigureAwait(false);
                }
            }).ConfigureAwait(false);
        }
        catch (Exception exception)
        {
            throw new InvalidOperationException(MapCameraError(exception), exception);
        }
        finally
        {
            _sessionGate.Release();
        }
    }

    public async Task StopLiveAsync()
    {
        await _sessionGate.WaitAsync().ConfigureAwait(false);
        try
        {
            await InvokeOnUiThreadAsync(async () => await DisposeActiveCaptureAsync().ConfigureAwait(false)).ConfigureAwait(false);
        }
        finally
        {
            _sessionGate.Release();
        }
    }

    private async Task EnsureSessionAsync(CameraDeviceInfo device, CameraCaptureRequest request)
    {
        var expectedLiveMode = request.LiveMode.ToString().ToLowerInvariant();
        if (_activeCapture is not null
            && string.Equals(_activeCameraId, device.Id, StringComparison.Ordinal)
            && string.Equals(_activeLiveMode, expectedLiveMode, StringComparison.Ordinal)
            && _activeMaxWidth == request.MaxWidth
            && _activeMaxHeight == request.MaxHeight
            && _activeJpegQuality == request.JpegQuality)
        {
            return;
        }

        await DisposeActiveCaptureAsync().ConfigureAwait(false);
        _activeCapture = await CreateCaptureAsync(device.Id, request).ConfigureAwait(false);
        _activeCameraId = device.Id;
        _activeCameraName = device.Name;
        _activeLiveMode = expectedLiveMode;
        _activeMaxWidth = request.MaxWidth;
        _activeMaxHeight = request.MaxHeight;
        _activeJpegQuality = request.JpegQuality;
    }

    private static async Task<MediaCapture> CreateCaptureAsync(string cameraId, CameraCaptureRequest request)
    {
        var capture = new MediaCapture();
        try
        {
            var settings = new MediaCaptureInitializationSettings
            {
                VideoDeviceId = cameraId,
                StreamingCaptureMode = StreamingCaptureMode.Video,
                MemoryPreference = MediaCaptureMemoryPreference.Cpu,
            };
            await capture.InitializeAsync(settings);
            await ConfigurePreferredPhotoFormatAsync(capture, request).ConfigureAwait(false);
            await ConfigurePreferredPreviewFormatAsync(capture, request).ConfigureAwait(false);
            await TryStartPreviewAsync(capture).ConfigureAwait(false);
            return capture;
        }
        catch
        {
            await DisposeCaptureAsync(capture).ConfigureAwait(false);
            throw;
        }
    }

    private static async Task<CameraFrameResult> CaptureFrameFromCaptureAsync(MediaCapture capture, string cameraName, CameraCaptureRequest request)
    {
        try
        {
            using var stream = new InMemoryRandomAccessStream();
            var jpegEncoding = ImageEncodingProperties.CreateJpeg();
            await RunWithTimeoutAsync(
                capture.CapturePhotoToStreamAsync(jpegEncoding, stream).AsTask(),
                "Kamera yakalama zaman asimina ugradi.")
                .ConfigureAwait(false);
            var rawBytes = await ReadAllBytesAsync(stream).ConfigureAwait(false);
            return BuildFrameResult(request, cameraName, rawBytes);
        }
        catch (Exception exception) when (ShouldFallbackToPreviewFrame(exception))
        {
            var previewBytes = await CapturePreviewFrameWithFallbackAsync(capture, request).ConfigureAwait(false);
            return BuildFrameResult(request, cameraName, previewBytes);
        }
    }

    private static CameraFrameResult BuildFrameResult(CameraCaptureRequest request, string cameraName, byte[] rawBytes)
    {
        var encoded = ResizeAndEncodeJpeg(rawBytes, request.MaxWidth, request.MaxHeight, request.JpegQuality);
        return new CameraFrameResult(
            CameraId: request.CameraId,
            CameraName: cameraName,
            Width: encoded.Width,
            Height: encoded.Height,
            Bytes: encoded.Bytes);
    }

    private static async Task<byte[]> ReadAllBytesAsync(IRandomAccessStream stream)
    {
        stream.Seek(0);
        using var input = stream.GetInputStreamAt(0);
        using var reader = new DataReader(input);
        await reader.LoadAsync((uint)stream.Size);
        var buffer = new byte[(int)stream.Size];
        reader.ReadBytes(buffer);
        return buffer;
    }

    private static EncodedFrame ResizeAndEncodeJpeg(byte[] rawBytes, int maxWidth, int maxHeight, int jpegQuality)
    {
        using var inputStream = new MemoryStream(rawBytes);
        using var originalBitmap = new Bitmap(inputStream);
        using var resizedBitmap = ResizeBitmapIfNeeded(originalBitmap, maxWidth, maxHeight);
        using var outputStream = new MemoryStream();
        var encoder = ImageCodecInfo.GetImageEncoders().First(codec => codec.FormatID == ImageFormat.Jpeg.Guid);
        using var encoderParameters = new EncoderParameters(1);
        encoderParameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, Math.Clamp(jpegQuality, 35, 90));
        resizedBitmap.Save(outputStream, encoder, encoderParameters);
        return new EncodedFrame(outputStream.ToArray(), resizedBitmap.Width, resizedBitmap.Height);
    }

    private static Bitmap ResizeBitmapIfNeeded(Bitmap source, int maxWidth, int maxHeight)
    {
        if (maxWidth <= 0 || maxHeight <= 0 || (source.Width <= maxWidth && source.Height <= maxHeight))
        {
            return new Bitmap(source);
        }

        var ratio = Math.Min(maxWidth / (double)source.Width, maxHeight / (double)source.Height);
        var targetWidth = Math.Max(1, (int)Math.Round(source.Width * ratio, MidpointRounding.AwayFromZero));
        var targetHeight = Math.Max(1, (int)Math.Round(source.Height * ratio, MidpointRounding.AwayFromZero));

        var resized = new Bitmap(targetWidth, targetHeight);
        resized.SetResolution(source.HorizontalResolution, source.VerticalResolution);
        using var graphics = Graphics.FromImage(resized);
        graphics.CompositingMode = System.Drawing.Drawing2D.CompositingMode.SourceCopy;
        graphics.CompositingQuality = System.Drawing.Drawing2D.CompositingQuality.HighQuality;
        graphics.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
        graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.HighQuality;
        graphics.PixelOffsetMode = System.Drawing.Drawing2D.PixelOffsetMode.HighQuality;
        graphics.DrawImage(source, 0, 0, targetWidth, targetHeight);
        return resized;
    }

    private async Task<CameraDeviceInfo> ResolveDeviceAsync(string cameraId)
    {
        var devices = await ListDevicesAsync().ConfigureAwait(false);
        if (devices.Count == 0)
        {
            throw new InvalidOperationException("Bu PC'de kullanilabilir kamera bulunamadi.");
        }

        var resolved = devices.FirstOrDefault(device => string.Equals(device.Id, cameraId, StringComparison.Ordinal))
            ?? devices[0];
        return resolved;
    }

    private async Task DisposeActiveCaptureAsync()
    {
        if (_activeCapture is not null)
        {
            await DisposeCaptureAsync(_activeCapture).ConfigureAwait(false);
            _activeCapture = null;
        }

        _activeCameraId = null;
        _activeCameraName = null;
        _activeLiveMode = null;
        _activeMaxWidth = 0;
        _activeMaxHeight = 0;
        _activeJpegQuality = 0;
        await Task.CompletedTask;
    }

    private static async Task ConfigurePreferredPhotoFormatAsync(MediaCapture capture, CameraCaptureRequest request)
    {
        await ConfigurePreferredStreamFormatAsync(capture, MediaStreamType.Photo, request).ConfigureAwait(false);
    }

    private static async Task ConfigurePreferredPreviewFormatAsync(MediaCapture capture, CameraCaptureRequest request)
    {
        await ConfigurePreferredStreamFormatAsync(capture, MediaStreamType.VideoPreview, request).ConfigureAwait(false);
    }

    private static async Task ConfigurePreferredStreamFormatAsync(MediaCapture capture, MediaStreamType streamType, CameraCaptureRequest request)
    {
        var candidates = capture.VideoDeviceController
            .GetAvailableMediaStreamProperties(streamType)
            .Select(property => CreateMediaPropertyCandidate(streamType, property))
            .Where(candidate => candidate is not null)
            .Select(candidate => candidate!)
            .ToArray();

        if (candidates.Length == 0)
        {
            return;
        }

        var targetWidth = request.MaxWidth > 0 ? request.MaxWidth : 1280;
        var targetHeight = request.MaxHeight > 0 ? request.MaxHeight : 720;
        var selected = candidates
            .OrderBy(property => Math.Abs((int)property.Width - targetWidth) + Math.Abs((int)property.Height - targetHeight))
            .ThenByDescending(property => string.Equals(property.Subtype, MediaEncodingSubtypes.Jpeg, StringComparison.OrdinalIgnoreCase))
            .First();

        try
        {
            await capture.VideoDeviceController
                .SetMediaStreamPropertiesAsync(streamType, selected.Properties)
                .AsTask()
                .ConfigureAwait(false);
        }
        catch
        {
            // Some camera drivers expose formats that still fail when selected.
            // Leave the default stream format in place and let later fallbacks handle it.
        }
    }

    private static MediaPropertyCandidate? CreateMediaPropertyCandidate(MediaStreamType streamType, IMediaEncodingProperties property)
    {
        return property switch
        {
            ImageEncodingProperties imageProperty when IsAllowedImageSubtype(streamType, imageProperty.Subtype) && imageProperty.Width > 0 && imageProperty.Height > 0
                => new MediaPropertyCandidate(imageProperty.Width, imageProperty.Height, imageProperty.Subtype, imageProperty),
            VideoEncodingProperties videoProperty when streamType == MediaStreamType.VideoPreview && videoProperty.Width > 0 && videoProperty.Height > 0
                => new MediaPropertyCandidate(videoProperty.Width, videoProperty.Height, videoProperty.Subtype, videoProperty),
            _ => null,
        };
    }

    private static bool IsAllowedImageSubtype(MediaStreamType streamType, string? subtype)
    {
        if (string.IsNullOrWhiteSpace(subtype))
        {
            return false;
        }

        if (streamType != MediaStreamType.Photo)
        {
            return true;
        }

        return string.Equals(subtype, MediaEncodingSubtypes.Jpeg, StringComparison.OrdinalIgnoreCase)
               || string.Equals(subtype, MediaEncodingSubtypes.Bgra8, StringComparison.OrdinalIgnoreCase)
               || string.Equals(subtype, MediaEncodingSubtypes.Argb32, StringComparison.OrdinalIgnoreCase)
               || string.Equals(subtype, MediaEncodingSubtypes.Rgb24, StringComparison.OrdinalIgnoreCase);
    }

    private static async Task TryStartPreviewAsync(MediaCapture capture)
    {
        try
        {
            await RunWithTimeoutAsync(
                capture.StartPreviewAsync().AsTask(),
                "Kamera onizlemesi zaman asimina ugradi.")
                .ConfigureAwait(false);
        }
        catch
        {
            // Some devices do not require or allow preview startup here.
        }
    }

    private static async Task<byte[]> CapturePreviewFrameWithFallbackAsync(MediaCapture capture, CameraCaptureRequest request)
    {
        try
        {
            return await CapturePreviewFrameAsJpegAsync(capture, request).ConfigureAwait(false);
        }
        catch (Exception exception) when (ShouldRetryWithLowerProfile(exception) && (request.MaxWidth > 1280 || request.MaxHeight > 720))
        {
            var saferRequest = request with
            {
                MaxWidth = Math.Min(request.MaxWidth, 1280),
                MaxHeight = Math.Min(request.MaxHeight, 720),
                JpegQuality = Math.Min(request.JpegQuality, 70),
            };

            await ConfigurePreferredPreviewFormatAsync(capture, saferRequest).ConfigureAwait(false);
            await ConfigurePreferredPhotoFormatAsync(capture, saferRequest).ConfigureAwait(false);
            return await CapturePreviewFrameAsJpegAsync(capture, saferRequest).ConfigureAwait(false);
        }
    }

    private static async Task<byte[]> CapturePreviewFrameAsJpegAsync(MediaCapture capture, CameraCaptureRequest request)
    {
        var targetWidth = request.MaxWidth > 0 ? request.MaxWidth : 1280;
        var targetHeight = request.MaxHeight > 0 ? request.MaxHeight : 720;

        using var videoFrame = new VideoFrame(BitmapPixelFormat.Bgra8, targetWidth, targetHeight);
        using var previewFrame = await RunWithTimeoutAsync(
            capture.GetPreviewFrameAsync(videoFrame).AsTask(),
            "Kamera onizleme karesi zaman asimina ugradi.")
            .ConfigureAwait(false);
        var sourceBitmap = previewFrame.SoftwareBitmap ?? videoFrame.SoftwareBitmap
            ?? throw new InvalidOperationException("Kamera onizleme karesi alinamadi.");

        var softwareBitmap = SoftwareBitmap.Convert(sourceBitmap, BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore);
        try
        {
            using var outputStream = new InMemoryRandomAccessStream();
            var encoder = await BitmapEncoder.CreateAsync(BitmapEncoder.JpegEncoderId, outputStream);
            encoder.SetSoftwareBitmap(softwareBitmap);
            encoder.IsThumbnailGenerated = false;
            encoder.BitmapTransform.ScaledWidth = (uint)targetWidth;
            encoder.BitmapTransform.ScaledHeight = (uint)targetHeight;
            encoder.BitmapTransform.InterpolationMode = BitmapInterpolationMode.Fant;
            await encoder.BitmapProperties.SetPropertiesAsync(new[]
            {
                new KeyValuePair<string, BitmapTypedValue>(
                    "/ImageQuality",
                    new BitmapTypedValue(Math.Clamp(request.JpegQuality, 35, 90) / 100.0, PropertyType.Single)),
            }.ToDictionary(pair => pair.Key, pair => pair.Value));
            await encoder.FlushAsync();
            return await ReadAllBytesAsync(outputStream).ConfigureAwait(false);
        }
        finally
        {
            softwareBitmap.Dispose();
        }
    }

    private static async Task DisposeCaptureAsync(MediaCapture capture)
    {
        try
        {
            await RunWithTimeoutAsync(
                capture.StopPreviewAsync().AsTask(),
                "Kamera onizlemesi kapatilamadi.")
                .ConfigureAwait(false);
        }
        catch
        {
            // Ignore: preview may not have been started or may already be closed.
        }

        capture.Dispose();
    }

    private static bool ShouldFallbackToPreviewFrame(Exception exception)
    {
        var combined = $"{exception.Message} {exception.InnerException?.Message}".Trim().ToLowerInvariant();
        return combined.Contains("medya türü")
               || combined.Contains("media type")
               || combined.Contains("photostate")
               || combined.Contains("işlem geçersiz")
               || combined.Contains("hardware mft")
               || combined.Contains("donanım mft");
    }

    private static bool ShouldRetryWithLowerProfile(Exception exception)
    {
        var combined = $"{exception.Message} {exception.InnerException?.Message}".Trim().ToLowerInvariant();
        return combined.Contains("hardware mft")
               || combined.Contains("donanım mft")
               || combined.Contains("out of resources")
               || combined.Contains("kaynak")
               || combined.Contains("medya türü")
               || combined.Contains("media type");
    }

    private static string MapCameraError(Exception exception)
    {
        var message = NormalizeUserVisibleCameraMessage(exception.Message);
        var combined = $"{message} {exception.InnerException?.Message}".Trim().ToLowerInvariant();
        var hresult = exception.HResult;

        if (combined.Contains("0xa00f4243")
            || combined.Contains("device in use")
            || combined.Contains("camera is being used")
            || hresult == unchecked((int)0xA00F4243))
        {
            return "Kamera baska bir uygulama tarafindan kullaniliyor olabilir.";
        }

        if (combined.Contains("access is denied")
            || combined.Contains("camera access was denied")
            || hresult == unchecked((int)0x80070005))
        {
            return "Kameraya erisim reddedildi. Windows gizlilik ayarlarini kontrol et.";
        }

        if (combined.Contains("element not found"))
        {
            return "Secilen kamera artik bagli degil veya bulunamadi.";
        }

        if (combined.Contains("hardware mft")
            || combined.Contains("donanım mft")
            || combined.Contains("out of resources")
            || combined.Contains("kaynak"))
        {
            return "Kamera secilen kaliteyle baslatilamadi. 720p veya daha dusuk kalite dene.";
        }

        if (combined.Contains("medya türü")
            || combined.Contains("media type")
            || combined.Contains("photostate"))
        {
            return "Kamera secilen mod veya kaliteyle uyumlu degil. Diger mod ya da daha dusuk kalite dene.";
        }

        return string.IsNullOrWhiteSpace(message)
            ? "Kamera acilamadi."
            : $"Kamera acilamadi: {message}";
    }

    private static string NormalizeUserVisibleCameraMessage(string? message)
    {
        if (string.IsNullOrWhiteSpace(message))
        {
            return string.Empty;
        }

        var parts = message
            .Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Where(part => !string.IsNullOrWhiteSpace(part))
            .Distinct(StringComparer.Ordinal)
            .ToArray();

        return parts.Length == 0 ? string.Empty : string.Join(" ", parts);
    }

    private static async Task<T> RunWithTimeoutAsync<T>(Task<T> operation, string timeoutMessage)
    {
        using var timeoutCts = new CancellationTokenSource();
        var delayTask = Task.Delay(CameraOperationTimeout, timeoutCts.Token);
        var completedTask = await Task.WhenAny(operation, delayTask).ConfigureAwait(false);
        if (completedTask != operation)
        {
            throw new TimeoutException(timeoutMessage);
        }
        timeoutCts.Cancel();
        return await operation.ConfigureAwait(false);
    }

    private static async Task RunWithTimeoutAsync(Task operation, string timeoutMessage)
    {
        using var timeoutCts = new CancellationTokenSource();
        var delayTask = Task.Delay(CameraOperationTimeout, timeoutCts.Token);
        var completedTask = await Task.WhenAny(operation, delayTask).ConfigureAwait(false);
        if (completedTask != operation)
        {
            throw new TimeoutException(timeoutMessage);
        }
        timeoutCts.Cancel();
        await operation.ConfigureAwait(false);
    }

    private Task<T> InvokeOnUiThreadAsync<T>(Func<Task<T>> action)
    {
        if (!_dispatcher.InvokeRequired)
        {
            return action();
        }

        var completion = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        _dispatcher.BeginInvoke(new MethodInvoker(async () =>
        {
            try
            {
                completion.SetResult(await action().ConfigureAwait(true));
            }
            catch (Exception exception)
            {
                completion.SetException(exception);
            }
        }));
        return completion.Task;
    }

    private Task InvokeOnUiThreadAsync(Func<Task> action)
    {
        return InvokeOnUiThreadAsync(async () =>
        {
            await action().ConfigureAwait(true);
            return true;
        });
    }

    public sealed record CameraDeviceInfo(string Id, string Name);

    public sealed record CameraFrameResult(string CameraId, string CameraName, int Width, int Height, byte[] Bytes);

    public sealed record CameraSessionInfo(string CameraId, string CameraName, CameraLiveMode LiveMode, bool SessionOpen);

    private sealed record EncodedFrame(byte[] Bytes, int Width, int Height);
    private sealed record MediaPropertyCandidate(uint Width, uint Height, string? Subtype, IMediaEncodingProperties Properties);
}

public sealed record CameraCaptureRequest(string CameraId, CameraLiveMode LiveMode, int MaxWidth, int MaxHeight, int JpegQuality);

public enum CameraLiveMode
{
    Session,
    Reopen,
}
