using System;
using System.Collections.Generic;
using System.Security.Cryptography;
using System.Text;

namespace EchoGuardDesktop
{
    public sealed class AuthenticatedSyncCodec
    {
        const string Alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        readonly byte[] _key;
        readonly Dictionary<string,long> _seen = new Dictionary<string,long>();
        public AuthenticatedSyncCodec(string code) {
            using (var hash = SHA512.Create()) _key = hash.ComputeHash(Encoding.UTF8.GetBytes("EchoGuard|sync|v2|" + NormalizeCode(code)));
        }
        public static string NormalizeCode(string code) {
            string value = System.Text.RegularExpressions.Regex.Replace((code ?? "").ToUpperInvariant(), @"[\s-]", "");
            if (value.Length != 16) throw new ArgumentException("连接码应为16位字母或数字");
            foreach (char c in value) if (Alphabet.IndexOf(c) < 0) throw new ArgumentException("连接码含有无效字符");
            return value;
        }
        public static string GenerateCode() {
            var bytes = Random(16); var text = new StringBuilder();
            foreach (byte b in bytes) text.Append(Alphabet[b & 31]);
            return text.ToString();
        }
        public static string DisplayCode(string code) {
            string value = NormalizeCode(code);
            return value.Substring(0,4)+"-"+value.Substring(4,4)+"-"+value.Substring(8,4)+"-"+value.Substring(12,4);
        }
        public string Encode(string payload, long now) {
            if (Encoding.UTF8.GetByteCount(payload) > 8192) throw new ArgumentException("消息过长");
            byte[] iv = Random(16), plain = Encoding.UTF8.GetBytes(now+"\n"+Convert.ToBase64String(Random(12))+"\n"+payload), encrypted;
            using (var aes = Aes.Create()) {
                aes.Key = Slice(_key,0,32); aes.IV = iv; aes.Mode = CipherMode.CBC; aes.Padding = PaddingMode.PKCS7;
                using (var transform = aes.CreateEncryptor()) encrypted = transform.TransformFinalBlock(plain,0,plain.Length);
            }
            var combined = new byte[iv.Length+encrypted.Length];
            Buffer.BlockCopy(iv,0,combined,0,iv.Length); Buffer.BlockCopy(encrypted,0,combined,iv.Length,encrypted.Length);
            string body = "EG2."+Convert.ToBase64String(combined);
            return body+"."+Convert.ToBase64String(Mac(body));
        }
        public string Decode(string packet, long now) {
            lock (_seen) try {
                if (packet == null || packet.Length > 16384) return null;
                string[] parts = packet.Split('.');
                if (parts.Length != 3 || parts[0] != "EG2") return null;
                byte[] actual = Convert.FromBase64String(parts[2]), expected = Mac(parts[0]+"."+parts[1]);
                if (actual.Length != expected.Length) return null;
                int different = 0; for (int i=0;i<actual.Length;i++) different |= actual[i]^expected[i];
                if (different != 0) return null;
                byte[] bytes = Convert.FromBase64String(parts[1]), plain;
                if (bytes.Length < 32 || (bytes.Length-16)%16 != 0) return null;
                using (var aes = Aes.Create()) {
                    aes.Key = Slice(_key,0,32); aes.IV = Slice(bytes,0,16); aes.Mode = CipherMode.CBC; aes.Padding = PaddingMode.PKCS7;
                    using (var transform = aes.CreateDecryptor()) plain = transform.TransformFinalBlock(bytes,16,bytes.Length-16);
                }
                string[] fields = Encoding.UTF8.GetString(plain).Split(new[]{'\n'},3);
                long timestamp;
                if (fields.Length != 3 || !long.TryParse(fields[0],out timestamp) || timestamp < now-120000 || timestamp > now+30000) return null;
                foreach (string nonce in new List<string>(_seen.Keys)) if (now-_seen[nonce] > 150000) _seen.Remove(nonce);
                if (_seen.ContainsKey(fields[1])) return null;
                if (_seen.Count >= 512) { foreach(string nonce in _seen.Keys) { _seen.Remove(nonce); break; } }
                _seen[fields[1]]=timestamp;
                return fields[2];
            } catch { return null; }
        }
        byte[] Mac(string body) { using(var mac = new HMACSHA256(Slice(_key,32,32))) return mac.ComputeHash(Encoding.ASCII.GetBytes(body)); }
        static byte[] Random(int count) { var bytes=new byte[count]; using(var rng=RandomNumberGenerator.Create()) rng.GetBytes(bytes); return bytes; }
        static byte[] Slice(byte[] bytes,int offset,int count) { var result=new byte[count]; Buffer.BlockCopy(bytes,offset,result,0,count); return result; }
    }
}
