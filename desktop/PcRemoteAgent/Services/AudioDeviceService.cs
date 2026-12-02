using System.Runtime.InteropServices;
using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace PcRemoteAgent.Services;

internal static class AudioDeviceService
{
    public static object GetAudioState()
    {
        using var enumerator = new MMDeviceEnumerator();
        var defaultOutput = GetDefaultEndpoint(enumerator, DataFlow.Render);
        var outputDevices = enumerator
            .EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active)
            .Select(device => new AudioDeviceEntry(
                Id: device.ID,
                Name: BuildDeviceName(device),
                IsDefault: defaultOutput?.ID == device.ID,
                DeviceNumber: null))
            .ToArray();

        var defaultInput = GetDefaultEndpoint(enumerator, DataFlow.Capture);
        var inputDevices = new List<AudioDeviceEntry>();
        for (var index = 0; index < WaveIn.DeviceCount; index++)
        {
            var caps = WaveIn.GetCapabilities(index);
            inputDevices.Add(new AudioDeviceEntry(
                Id: $"wavein:{index}",
                Name: caps.ProductName,
                IsDefault: index == 0 || string.Equals(defaultInput?.FriendlyName, caps.ProductName, StringComparison.OrdinalIgnoreCase),
                DeviceNumber: index));
        }

        var volumeLevel = defaultOutput is null
            ? 0
            : (int)Math.Round(defaultOutput.AudioEndpointVolume.MasterVolumeLevelScalar * 100);
        var muted = defaultOutput?.AudioEndpointVolume.Mute ?? false;

        return new
        {
            outputDevices,
            inputDevices = inputDevices.ToArray(),
            defaultOutputId = defaultOutput?.ID,
            defaultOutputName = defaultOutput?.FriendlyName,
            defaultInputId = defaultInput?.ID,
            defaultInputName = defaultInput?.FriendlyName,
            volumeLevel,
            muted,
        };
    }

    public static object SetDefaultOutputDevice(string deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
        {
            throw new InvalidOperationException("Ses cikis cihazi secilmedi.");
        }

        using var enumerator = new MMDeviceEnumerator();
        var device = enumerator.GetDevice(deviceId);
        var policyType = Type.GetTypeFromCLSID(PolicyConfigClientId, throwOnError: true)
            ?? throw new InvalidOperationException("Windows ses cihazı yöneticisi bulunamadı.");
        var policy = (IPolicyConfig)(Activator.CreateInstance(policyType)
            ?? throw new InvalidOperationException("Windows ses cihazı yöneticisi başlatılamadı."));
        for (var role = 0; role <= 2; role++)
        {
            Marshal.ThrowExceptionForHR(policy.SetDefaultEndpoint(device.ID, role));
        }

        return GetAudioState();
    }

    public static object SetDefaultOutputVolume(int level)
    {
        using var enumerator = new MMDeviceEnumerator();
        var output = GetDefaultEndpoint(enumerator, DataFlow.Render)
            ?? throw new InvalidOperationException("Varsayilan ses cikis cihazi bulunamadi.");
        var normalized = Math.Clamp(level, 0, 100) / 100f;
        output.AudioEndpointVolume.MasterVolumeLevelScalar = normalized;
        output.AudioEndpointVolume.Mute = false;
        return GetAudioState();
    }

    public static MMDevice? GetOutputDeviceById(string? deviceId)
    {
        if (string.IsNullOrWhiteSpace(deviceId))
        {
            return null;
        }

        try
        {
            return new MMDeviceEnumerator().GetDevice(deviceId);
        }
        catch
        {
            return null;
        }
    }

    private static MMDevice? GetDefaultEndpoint(MMDeviceEnumerator enumerator, DataFlow flow)
    {
        try
        {
            return enumerator.GetDefaultAudioEndpoint(flow, Role.Multimedia);
        }
        catch
        {
            return null;
        }
    }

    private static string BuildDeviceName(MMDevice device)
    {
        var name = device.FriendlyName;
        return string.IsNullOrWhiteSpace(name) ? device.ID : name;
    }

    private sealed record AudioDeviceEntry(string Id, string Name, bool IsDefault, int? DeviceNumber);

    private static readonly Guid PolicyConfigClientId = new("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9");

    [ComImport]
    [Guid("F8679F50-850A-41CF-9C72-430F290290C8")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPolicyConfig
    {
        int GetMixFormat();
        int GetDeviceFormat();
        int ResetDeviceFormat();
        int SetDeviceFormat();
        int GetProcessingPeriod();
        int SetProcessingPeriod();
        int GetShareMode();
        int SetShareMode();
        int GetPropertyValue();
        int SetPropertyValue();
        int SetDefaultEndpoint([MarshalAs(UnmanagedType.LPWStr)] string deviceId, int role);
        int SetEndpointVisibility();
    }
}
