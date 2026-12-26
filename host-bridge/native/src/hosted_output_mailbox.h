#pragma once

#include <atomic>
#include <bitset>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <optional>
#include <string>
#include <utility>

namespace hostbridge {

enum class HostedOutputOp : int32_t { Create=0, Configure=1, Remove=2 };

struct HostedOutputRequest {
    HostedOutputOp op;
    std::string name;
    int32_t width=0,height=0,x=0,y=0;
    uint32_t scale120=120,transform=0;
};

struct HostedOutputResult {
    bool success=false;
    std::string name,reason;
};

// One in-flight topology mutation. No caller waits on the dispatch thread.
// The mutex guards only short state transitions; libwayland calls are outside
// it. Once sent, a timeout/cancellation means the remote topology is unknown:
// retire this connection's control authority rather than retrying a mutation.
class HostedOutputMailbox {
public:
    using Clock=std::chrono::steady_clock;
    static constexpr auto Timeout=std::chrono::seconds(4);
    struct Command { uint32_t serial; HostedOutputRequest request; };
    struct Reply { Command command; HostedOutputResult result; };

    void admit() {
        std::lock_guard<std::mutex> lock(mutex_);
        if (authorityLost_) return; // a retired channel cannot be revived
        available_=true;
        pointerArmed_=true;
        layoutEpoch_=++nextEpoch_;
    }

    bool available() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return available_;
    }

    // Terminal state, not capability absence, pending work or a known refusal.
    bool authorityLost(Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        return authorityLost_;
    }

    static bool validName(const std::string& name) {
        if (name.empty() || name.size()>=64) return false;
        for (unsigned char c:name)
            if (!((c>='a' && c<='z') || (c>='A' && c<='Z') ||
                (c>='0' && c<='9') || c=='.' || c=='_' || c=='-')) return false;
        return true;
    }

    static bool valid(const HostedOutputRequest& r) {
        if (r.op==HostedOutputOp::Create) {
            if (!r.name.empty()) return false;
        } else if (r.op==HostedOutputOp::Configure || r.op==HostedOutputOp::Remove) {
            if (!validName(r.name)) return false;
        } else return false;
        if (r.op==HostedOutputOp::Remove) return true;
        return r.width>=64 && r.width<=4096 && r.height>=64 && r.height<=4096 &&
            r.x>=-16384 && r.x<=16384 && r.y>=-16384 && r.y<=16384 &&
            r.scale120>=30 && r.scale120<=480 && r.transform<=7;
    }

    uint32_t submit(HostedOutputRequest request,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!available_ || active_ || !valid(request)) return 0;
        // A HostBridge may reconnect while an earlier coroutine is polling.
        // Never reuse a wire serial in another connection in this process.
        const auto next=next_.fetch_add(1,std::memory_order_relaxed)+1;
        if (next>UINT32_MAX) return 0;
        const uint32_t serial=static_cast<uint32_t>(next);
        active_.emplace(State{Command{serial,std::move(request)},now+Timeout,false,{},{}});
        // The last pointer position belongs to the prior topology. Require
        // a new admitted motion even if the request later gets refused.
        pointerArmed_=false;
        layoutEpoch_=++nextEpoch_;
        return serial;
    }

    std::optional<Command> take(Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!available_ || !active_ || active_->sent || active_->terminal) return {};
        active_->sent=true;
        return active_->command;
    }

    // Called only by the dispatch thread on a matching compositor event.
    void reply(uint32_t serial,HostedOutputResult result,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!available_ || !active_ || active_->command.serial!=serial ||
                !active_->sent || active_->terminal || active_->reply) return;
        // Reject a success whose identity is absent or belongs to another output.
        if (result.success && (!validName(result.name) ||
                (active_->command.request.op!=HostedOutputOp::Create &&
                 result.name!=active_->command.request.name))) {
            retireLocked();
            active_->terminal=HostedOutputResult{false,{},"Compositor returned an unexpected output identity"};
        } else if (!result.success) {
            active_->terminal=std::move(result);
        } else active_->reply=std::move(result);
    }

    std::optional<Reply> awaitingRegistry(Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!active_ || active_->terminal || !active_->reply) return {};
        return Reply{active_->command,*active_->reply};
    }

    // Publish the placement snapshot before the caller can observe success.
    template<typename Publish>
    bool confirm(uint32_t serial,Publish publish,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!available_ || !active_ || active_->command.serial!=serial ||
                active_->terminal || !active_->reply) return false;
        publish();
        active_->terminal=std::move(active_->reply);
        return true;
    }

    bool pending() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return active_ && !active_->terminal;
    }

    // Pointer requests share the mutation mutex with submit/confirm. The
    // caller marshals the Wayland request while the gate is held, not after
    // a separate optimistic capability check. Releases of buttons actually
    // pressed through this gate must survive an uncertain topology.
    template<typename Send>
    bool pointerMotion(Send send,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!layoutReadyLocked()) return false;
        send();
        pointerArmed_=true;
        return true;
    }
    // Named absolute motion is computed from a placement snapshot on the
    // Android side. Reject it if a mutation or reconnect intervened between
    // reading that snapshot and marshaling the pointer request.
    uint64_t pointerEpoch() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return layoutReadyLocked()?layoutEpoch_:0;
    }
    void disarmPointer() {
        std::lock_guard<std::mutex> lock(mutex_);
        pointerArmed_=false;
    }
    template<typename Send>
    bool pointerMotionForEpoch(uint64_t epoch,Send send,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!epoch || epoch!=layoutEpoch_ || !layoutReadyLocked()) {
            pointerArmed_=false;
            return false;
        }
        send();
        pointerArmed_=true;
        return true;
    }
    template<typename Send>
    bool pointerButton(uint32_t code,bool pressed,Send send,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (code>=heldButtons_.size()) return false;
        if (pressed) {
            if (!layoutReadyLocked() || !pointerArmed_ || heldButtons_.test(code)) return false;
            send();
            heldButtons_.set(code);
        } else {
            if (!heldButtons_.test(code)) return false;
            send();
            heldButtons_.reset(code);
        }
        return true;
    }
    template<typename Send>
    bool pointerScroll(Send send,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!layoutReadyLocked() || !pointerArmed_) return false;
        send();
        return true;
    }

    // Readers must not receive a stale arrangement during a mutation or
    // after an uncertain response. The read callback uses only a short
    // placement mutex, in the same lock order as confirm().
    template<typename Read>
    auto readCoherent(Read read) const -> std::optional<decltype(read())> {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!layoutReadyLocked()) return {};
        return read();
    }

    // Missing commands never wait. A reply can be consumed at most once.
    std::optional<HostedOutputResult> poll(uint32_t serial,Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!active_ || active_->command.serial!=serial)
            return HostedOutputResult{false,{},"Output operation is no longer active"};
        if (!active_->terminal) return {};
        auto result=std::move(active_->terminal);
        active_.reset();
        return result;
    }

    void cancel(uint32_t serial) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!active_ || active_->command.serial!=serial) return;
        // A confirmed mutation may already be reflected in the layout. A
        // sent mutation without a confirmed reply must not be retried.
        if (active_->sent && (!active_->terminal || active_->terminal->success))
            retireLocked();
        active_.reset();
    }

    void invalidate(const char* reason) {
        std::lock_guard<std::mutex> lock(mutex_);
        retireLocked();
        if (active_ && (!active_->terminal || active_->terminal->success)) active_->terminal=HostedOutputResult{false,{},reason};
    }

    // Poll timeout for dispatcher (rounded up). Never requires a main-thread wait.
    int waitMs(Clock::time_point now=Clock::now()) {
        std::lock_guard<std::mutex> lock(mutex_);
        expireLocked(now);
        if (!active_ || active_->terminal) return -1;
        return static_cast<int>(std::chrono::ceil<std::chrono::milliseconds>(active_->deadline-now).count());
    }

private:
    struct State {
        Command command;
        Clock::time_point deadline;
        bool sent;
        std::optional<HostedOutputResult> reply,terminal;
    };
    bool layoutReadyLocked() const { return available_ && (!active_ || active_->terminal); }
    void retireLocked() {
        available_=false;
        authorityLost_=true;
    }
    void expireLocked(Clock::time_point now) {
        if (!active_ || active_->terminal || now<active_->deadline) return;
        if (active_->sent) retireLocked();
        active_->terminal=HostedOutputResult{false,{},active_->sent
            ?"Output operation timed out; reconnect before changing displays"
            :"Output operation expired before dispatch"};
    }
    mutable std::mutex mutex_;
    bool available_=false;
    bool authorityLost_=false;
    bool pointerArmed_=false;
    uint64_t layoutEpoch_=0;
    inline static std::atomic<uint64_t> nextEpoch_{0};
    // Linux evdev KEY_MAX is 0x2ff; pointer buttons are a bounded subset.
    std::bitset<0x300> heldButtons_;
    inline static std::atomic<uint64_t> next_{0};
    std::optional<State> active_;
};

} // namespace hostbridge
