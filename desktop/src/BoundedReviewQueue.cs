using System;
using System.Collections.Generic;

namespace EchoGuardDesktop
{
    /// <summary>
    /// 线程安全的有界串行复核队列：对同一时间窗口只保留最近若干句段，超限自动丢弃最旧条目并擦除音频。
    /// </summary>
    public sealed class BoundedReviewQueue<T>
    {
        public sealed class StartToken
        {
            public long Token;
            public T First;
        }

        private readonly int _capacity;
        private readonly Action<T> _discard;
        private readonly Queue<T> _waiting = new Queue<T>();
        private readonly object _sync = new object();
        private long _nextToken;
        private long? _activeToken;

        public BoundedReviewQueue(int capacity, Action<T> discard)
        {
            if (capacity <= 0) throw new ArgumentOutOfRangeException("capacity");
            _capacity = capacity;
            _discard = discard ?? delegate { };
        }

        /// <summary>尝试投递复核任务；若当前空闲则返回启动令牌，否则入队等待。</summary>
        public StartToken Offer(T value)
        {
            lock (_sync)
            {
                if (!_activeToken.HasValue)
                {
                    long token = ++_nextToken;
                    _activeToken = token;
                    return new StartToken { Token = token, First = value };
                }
                if (_waiting.Count == _capacity)
                {
                    _discard(_waiting.Dequeue());
                }
                _waiting.Enqueue(value);
                return null;
            }
        }

        /// <summary>当前任务完成后提取下一条待处理任务，队列为空则释放活跃令牌。</summary>
        public T Next(long token)
        {
            lock (_sync)
            {
                if (!_activeToken.HasValue || _activeToken.Value != token) return default(T);
                if (_waiting.Count > 0) return _waiting.Dequeue();
                _activeToken = null;
                return default(T);
            }
        }

        /// <summary>清空尚未执行的排队任务并触发音频擦除回调。</summary>
        public void ClearWaiting()
        {
            lock (_sync)
            {
                while (_waiting.Count > 0) _discard(_waiting.Dequeue());
            }
        }

        /// <summary>异常或会话切换时中止当前令牌并清理所有排队任务。</summary>
        public void Abort(long token)
        {
            lock (_sync)
            {
                if (!_activeToken.HasValue || _activeToken.Value != token) return;
                while (_waiting.Count > 0) _discard(_waiting.Dequeue());
                _activeToken = null;
            }
        }
    }
}
