using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.InteropServices;

namespace EchoGuardDesktop
{
    /// <summary>Temporarily attenuates other Windows audio sessions and restores them.</summary>
    public sealed class SystemAudioDucker : IDisposable
    {
        sealed class Saved { public ISimpleAudioVolume Volume; public float Original, Applied; }
        readonly List<Saved> _saved = new List<Saved>();
        public string Error { get; private set; }
        public int Duck(float factor, int? onlyProcessId = null)
        {
            lock (_saved)
            {
                Restore();
                Error = null;
                object enumerator = null;
                try
                {
                    var ignored = Descendants(Process.GetCurrentProcess().Id);
                    enumerator = new MMDeviceEnumerator();
                    var devEnum = (IMMDeviceEnumerator)enumerator;
                    var seenKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    foreach (int role in new[] { 1, 0 })
                    {
                        IMMDevice device = null;
                        object manager = null;
                        IAudioSessionEnumerator list = null;
                        try
                        {
                            if (devEnum.GetDefaultAudioEndpoint(0, role, out device) < 0 || device == null) continue;
                            Guid managerId = typeof(IAudioSessionManager2).GUID;
                            if (device.Activate(ref managerId, 23, IntPtr.Zero, out manager) < 0 || manager == null) continue;
                            if (((IAudioSessionManager2)manager).GetSessionEnumerator(out list) < 0 || list == null) continue;
                            int count;
                            if (list.GetCount(out count) < 0) continue;
                            for (int i = 0; i < count; i++)
                            {
                                IAudioSessionControl control;
                                if (list.GetSession(i, out control) < 0 || control == null) continue;
                                bool keep = false;
                                try
                                {
                                    uint pid; int state;
                                    var extended = (IAudioSessionControl2)control;
                                    if (extended.GetProcessId(out pid) < 0 || pid == 0) continue;
                                    if (onlyProcessId.HasValue ? pid != (uint)onlyProcessId.Value : ignored.Contains((int)pid)) continue;
                                    if (control.GetState(out state) < 0 || state != 1) continue;
                                    string instanceId = null;
                                    try { extended.GetSessionInstanceIdentifier(out instanceId); } catch { }
                                    string dedupKey = pid + "|" + (instanceId ?? "");
                                    if (!seenKeys.Add(dedupKey)) continue;
                                    var volume = (ISimpleAudioVolume)control;
                                    float original; bool muted;
                                    if (volume.GetMasterVolume(out original) < 0 || volume.GetMute(out muted) < 0 || muted) continue;
                                    float applied = original * Math.Max(0f, Math.Min(1f, factor));
                                    Guid context = Guid.Empty;
                                    if (volume.SetMasterVolume(applied, ref context) < 0) continue;
                                    _saved.Add(new Saved { Volume = volume, Original = original, Applied = applied });
                                    keep = true;
                                }
                                finally { if (!keep) Release(control); }
                            }
                        }
                        finally { Release(list); Release(manager); Release(device); }
                    }
                    return _saved.Count;
                }
                catch(Exception error) { Error=error.Message; Restore(); return 0; }
                finally { Release(enumerator); }
            }
        }
        public void Restore()
        {
            lock (_saved)
            {
                foreach(var saved in _saved) try {
                    float current;
                    // Respect a meaningful manual volume change, while tolerating audio driver quantization drift.
                    if (saved.Volume.GetMasterVolume(out current) >= 0 && Math.Abs(current-saved.Applied) < .015f)
                    { Guid context=Guid.Empty; saved.Volume.SetMasterVolume(saved.Original,ref context); }
                } catch { }
                finally { Release(saved.Volume); }
                _saved.Clear();
            }
        }
        public void Dispose() { Restore(); }
        public static float? ReadProcessVolume(int processId)
        {
            object enumerator=null,endpoint=null,manager=null,sessions=null;
            try {
                enumerator=new MMDeviceEnumerator();
                IMMDevice device;Check(((IMMDeviceEnumerator)enumerator).GetDefaultAudioEndpoint(0,1,out device));endpoint=device;
                Guid id=typeof(IAudioSessionManager2).GUID;Check(device.Activate(ref id,23,IntPtr.Zero,out manager));
                IAudioSessionEnumerator list;Check(((IAudioSessionManager2)manager).GetSessionEnumerator(out list));sessions=list;
                int count;Check(list.GetCount(out count));
                for(int i=0;i<count;i++) {
                    IAudioSessionControl control;if(list.GetSession(i,out control)<0)continue;
                    try { uint pid;float volume;int state;
                        if(((IAudioSessionControl2)control).GetProcessId(out pid)>=0 && pid==(uint)processId &&
                            control.GetState(out state)>=0 && state==1 &&
                            ((ISimpleAudioVolume)control).GetMasterVolume(out volume)>=0)return volume;
                    } finally { Release(control); }
                }
                return null;
            } finally { Release(sessions);Release(manager);Release(endpoint);Release(enumerator); }
        }
        static void Check(int result) { Marshal.ThrowExceptionForHR(result); }
        static void Release(object value) { if (value != null && Marshal.IsComObject(value)) try { Marshal.ReleaseComObject(value); } catch { } }
        static HashSet<int> Descendants(int root)
        {
            var result=new HashSet<int>{root};
            var parents=new Dictionary<int,int>();
            IntPtr snapshot=CreateToolhelp32Snapshot(2,0);
            if(snapshot == new IntPtr(-1)) return result;
            try {
                var entry=new PROCESSENTRY32(); entry.dwSize=(uint)Marshal.SizeOf(entry);
                if(Process32First(snapshot,ref entry)) do { parents[(int)entry.th32ProcessID]=(int)entry.th32ParentProcessID; } while(Process32Next(snapshot,ref entry));
                bool changed;
                do { changed=false; foreach(var pair in parents) if(result.Contains(pair.Value) && result.Add(pair.Key)) changed=true; } while(changed);
            } finally { CloseHandle(snapshot); }
            return result;
        }
        [StructLayout(LayoutKind.Sequential,CharSet=CharSet.Unicode)]
        struct PROCESSENTRY32 {
            public uint dwSize,cntUsage,th32ProcessID; public UIntPtr th32DefaultHeapID;
            public uint th32ModuleID,cntThreads,th32ParentProcessID; public int pcPriClassBase; public uint dwFlags;
            [MarshalAs(UnmanagedType.ByValTStr,SizeConst=260)] public string szExeFile;
        }
        [DllImport("kernel32.dll")] static extern IntPtr CreateToolhelp32Snapshot(uint flags,uint pid);
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern bool Process32First(IntPtr snapshot,ref PROCESSENTRY32 entry);
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern bool Process32Next(IntPtr snapshot,ref PROCESSENTRY32 entry);
        [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
    }
    [ComImport,Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class MMDeviceEnumerator {}
    [ComImport,Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceEnumerator {
        [PreserveSig] int EnumAudioEndpoints(int flow,uint mask,out IntPtr devices);
        [PreserveSig] int GetDefaultAudioEndpoint(int flow,int role,out IMMDevice device);
    }
    [ComImport,Guid("D666063F-1587-4E43-81F1-B948E807363F"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDevice { [PreserveSig] int Activate(ref Guid id,uint context,IntPtr activation,[MarshalAs(UnmanagedType.IUnknown)] out object result); }
    [ComImport,Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionManager2 {
        [PreserveSig] int GetAudioSessionControl(ref Guid id,uint flags,out IAudioSessionControl control);
        [PreserveSig] int GetSimpleAudioVolume(ref Guid id,uint flags,out ISimpleAudioVolume volume);
        [PreserveSig] int GetSessionEnumerator(out IAudioSessionEnumerator enumerator);
    }
    [ComImport,Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionEnumerator {
        [PreserveSig] int GetCount(out int count);
        [PreserveSig] int GetSession(int index,out IAudioSessionControl control);
    }
    [ComImport,Guid("F4B1A599-7266-4319-A8CA-E70ACB11E8CD"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionControl {
        [PreserveSig] int GetState(out int state);
    }
    [ComImport,Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionControl2 {
        [PreserveSig] int GetState(out int state);
        [PreserveSig] int GetDisplayName([MarshalAs(UnmanagedType.LPWStr)] out string text);
        [PreserveSig] int SetDisplayName([MarshalAs(UnmanagedType.LPWStr)] string text,ref Guid context);
        [PreserveSig] int GetIconPath([MarshalAs(UnmanagedType.LPWStr)] out string path);
        [PreserveSig] int SetIconPath([MarshalAs(UnmanagedType.LPWStr)] string path,ref Guid context);
        [PreserveSig] int GetGroupingParam(out Guid id);
        [PreserveSig] int SetGroupingParam(ref Guid id,ref Guid context);
        [PreserveSig] int RegisterAudioSessionNotification(IntPtr events);
        [PreserveSig] int UnregisterAudioSessionNotification(IntPtr events);
        [PreserveSig] int GetSessionIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string text);
        [PreserveSig] int GetSessionInstanceIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string text);
        [PreserveSig] int GetProcessId(out uint pid);
        [PreserveSig] int IsSystemSoundsSession();
        [PreserveSig] int SetDuckingPreference([MarshalAs(UnmanagedType.Bool)] bool optOut);
    }
    [ComImport,Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ISimpleAudioVolume {
        [PreserveSig] int SetMasterVolume(float volume,ref Guid context);
        [PreserveSig] int GetMasterVolume(out float volume);
        [PreserveSig] int SetMute([MarshalAs(UnmanagedType.Bool)] bool mute,ref Guid context);
        [PreserveSig] int GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
    }
}
