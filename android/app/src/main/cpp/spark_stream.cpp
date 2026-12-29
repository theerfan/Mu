#include "spark_stream.h"
#include "audio_engine.h"
#include <android/log.h>
#include <cerrno>
#include <cstring>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/resource.h>

namespace mu {
namespace {
using namespace spark;

// usbfs places the packet descriptors immediately after the variable-size URB.
// Keep buffers and URBs stable until cancellation and reaping are finished.
struct Transfer {
  alignas(usbdevfs_urb) unsigned char storage[sizeof(usbdevfs_urb) + Packets * sizeof(usbdevfs_iso_packet_desc)]{};
  uint8_t bytes[Packets * MaxPacket]{};
  usbdevfs_urb* urb = new (storage) usbdevfs_urb{};
  bool pending = false;
  bool input = false;

  bool submit(int fd, int maxInput) {
    urb->type = USBDEVFS_URB_TYPE_ISO;
    urb->endpoint = input ? 0x81 : 0x02;
    urb->flags = USBDEVFS_URB_ISO_ASAP;
    urb->number_of_packets = Packets;
    urb->buffer = bytes;
    urb->buffer_length = 0;
    urb->usercontext = this;
    urb->status = urb->actual_length = urb->error_count = 0;
    for (int i = 0; i < Packets; ++i) {
      auto& packet = urb->iso_frame_desc[i];
      packet.length = input ? maxInput : outputBytes(i);
      packet.actual_length = packet.status = 0;
      urb->buffer_length += packet.length;
    }
    pending = ioctl(fd, USBDEVFS_SUBMITURB, urb) == 0;
    return pending;
  }
  bool unpack(int stride, float* dst) const {
    int lengths[Packets];
    for (int i = 0; i < Packets; ++i) {
      const auto& p = urb->iso_frame_desc[i];
      // Some hosts flag the 45th sample as overflow on the 88-byte GO
      // endpoint. Only keep a full, bounded prefix actually returned by USB.
      const bool truncated = stride == 88 && p.actual_length == 88 && (int)p.status == -EOVERFLOW;
      if ((p.status != 0 && !truncated) || p.actual_length > p.length) return false;
      lengths[i] = (int)p.actual_length;
    }
    return decode(bytes, stride, lengths, dst);
  }
};
}  // namespace

std::string SparkStream::failure() const {
  const auto step = failedStep_.load();
  if (!step) return {};
  return std::string("Spark GO USB ") + step + " failed (" + std::to_string(failedCode_.load()) + ").";
}

void SparkStream::start() {
  failedStep_.store(nullptr);
  running_.store(true);
  thread_ = std::thread(&SparkStream::run, this);
}

void SparkStream::stop() {
  running_.store(false);
  if (thread_.joinable()) thread_.join();
}

void SparkStream::run() {
  using namespace spark;
  setpriority(PRIO_PROCESS, 0, -12);
  Transfer queue[2 * QueueDepth];
  float stereo[Frames * OutputChannels]{};
  int badIn = 0, badOut = 0;
  long long read = 0;
  auto fail = [&](const char* step, int code) {
    __android_log_print(ANDROID_LOG_WARN, "MuAudio", "GO USB %s failed (%d)", step, code);
    failedCode_.store(code);
    failedStep_.store(step);  // All step names have static storage.
    engine_.disconnected_.store(true);
    running_.store(false);
  };
  auto schedule = [&](Transfer& t) {
    if (!t.input) {
      engine_.onAudioReady(nullptr, stereo, Frames);
      encode(stereo, t.bytes);
    }
    if (!t.submit(fd_, maxInput_)) fail(t.input ? "capture" : "playback", errno);
  };
  for (int i = 0; i < 2 * QueueDepth && running_.load(); ++i) {
    queue[i].input = i % 2 == 0;
    schedule(queue[i]);
  }
  pollfd pfd{fd_, POLLOUT, 0};
  int timeouts = 0;
  while (running_.load()) {
    usbdevfs_urb* done = nullptr;
    if (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) < 0) {
      if (errno == EINTR) continue;
      if (errno != EAGAIN) { fail("reap", errno); break; }
      const int r = poll(&pfd, 1, 40);
      if (r < 0 && errno == EINTR) continue;
      if (r < 0 || pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) { fail("poll", r < 0 ? errno : pfd.revents); break; }
      if (++timeouts >= 25) { fail("timeout", ETIMEDOUT); break; }
      continue;
    }
    timeouts = 0;
    auto& t = *static_cast<Transfer*>(done->usercontext);
    t.pending = false;
    if (done->status != 0) { fail("transfer", done->status); break; }
    if (t.input) {
      if (t.unpack(maxInput_, engine_.inBuf_.data())) {
        badIn = 0;
      } else {
        if (++badIn >= 30) { fail("input packets", done->error_count); break; }
        std::fill_n(engine_.inBuf_.data(), Frames, 0.f);
      }
      read += Frames;
      engine_.pushCapture(Frames, read);
    } else {
      badOut = done->error_count ? badOut + 1 : 0;
      if (badOut >= 30) { fail("output packets", done->error_count); break; }
    }
    if (running_.load()) schedule(t);
  }
  for (auto& t : queue) if (t.pending) ioctl(fd_, USBDEVFS_DISCARDURB, t.urb);
  usbdevfs_urb* done = nullptr;
  while (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) == 0 || errno == EINTR) {}
}
} // namespace mu
