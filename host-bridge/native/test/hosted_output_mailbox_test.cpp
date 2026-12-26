#include "../src/hosted_output_mailbox.h"
#include <cassert>
#include <iostream>

using namespace hostbridge;
using Clock=HostedOutputMailbox::Clock;
using namespace std::chrono_literals;

int main() {
    auto t=Clock::time_point{};
    HostedOutputRequest create{HostedOutputOp::Create,{},800,600,960,0,60,0};
    HostedOutputRequest configure{HostedOutputOp::Configure,"HEADLESS-2",640,480,960,0,30,1};
    HostedOutputRequest remove{HostedOutputOp::Remove,"HEADLESS-2"};
    HostedOutputMailbox m;
    assert(!m.available() && !m.authorityLost(t) && m.submit(create,t)==0);
    m.admit();
    auto invalid=create;invalid.scale120=29;
    assert(m.submit(invalid,t)==0);
    invalid=create;invalid.width=50000;
    assert(m.submit(invalid,t)==0);
    assert(m.submit({HostedOutputOp::Configure,"",800,600,0,0,120,0},t)==0);
    auto first=m.submit(create,t);
    assert(first && m.submit(configure,t)==0 && m.pending() && !m.authorityLost(t));
    assert(!m.poll(first,t));
    assert(!m.readCoherent([]{return 1;}));
    auto command=m.take(t);
    assert(command && command->serial==first && command->request.scale120==60);
    assert(!m.take(t));
    // A foreign or stale serial cannot cross into this command.
    m.reply(first+1,{true,"HEADLESS-2",{}},t);
    assert(!m.awaitingRegistry(t) && !m.poll(first,t));
    m.reply(first,{true,"HEADLESS-2",{}},t);
    assert(m.awaitingRegistry(t) && !m.poll(first,t)); // until actual registry has caught up
    bool published=false;
    assert(m.confirm(first,[&]{published=true;},t) && published);
    assert(m.readCoherent([]{return 1;})==1);
    auto result=m.poll(first,t);
    assert(result && result->success && result->name=="HEADLESS-2");
    assert(m.poll(first,t)->success==false && !m.pending());
    auto second=m.submit(configure,t);
    assert(second && second!=first);
    assert(m.take(t)->request.scale120==30);
    m.reply(second,{true,"HEADLESS-1",{}},t); // wrong output identity poisons this control channel
    assert(!m.available() && m.authorityLost(t) && !m.poll(second,t)->success);
    m.admit(); assert(m.authorityLost(t) && !m.available());

    HostedOutputMailbox n; n.admit();
    auto queued=n.submit(create,t);
    assert(queued && n.waitMs(t)==4000 && n.waitMs(t+3999ms)==1);
    assert(!n.take(t+4s));
    assert(n.available() && !n.authorityLost(t+4s) && !n.poll(queued,t+4s)->success);
    auto sent=n.submit(create,t+4s); assert(sent && n.take(t+4s));
    assert(!n.authorityLost(t+7999ms));
    assert(n.authorityLost(t+8s) && n.waitMs(t+8s)==-1 && !n.available());
    n.reply(sent,{true,"HEADLESS-9",{}},t+8s); // late success cannot revive timed-out output state
    assert(!n.poll(sent,t+8s)->success && n.submit(create,t+8s)==0);

    HostedOutputMailbox other;other.admit();
    auto id=other.submit(remove,t);
    assert(id>sent && other.take(t));
    other.reply(id,{false,"HEADLESS-2","At least one output must stay enabled"},t);
    result=other.poll(id,t);
    assert(result && !result->success && other.available() && !other.authorityLost(t));
    auto cancel=other.submit(remove,t);
    other.cancel(cancel); // queued, never sent
    assert(other.available() && !other.authorityLost(t) && !other.take(t));
    cancel=other.submit(remove,t);
    assert(other.take(t));
    other.cancel(cancel); // sent, remote result ambiguous
    assert(!other.available() && other.authorityLost(t));
    assert(other.poll(cancel,t)->success==false);
    HostedOutputMailbox gone;gone.admit();
    auto goneId=gone.submit(create,t);assert(gone.take(t));
    gone.invalidate("Compositor disconnected");
    assert(!gone.available() && gone.authorityLost(t) && gone.poll(goneId,t)->reason=="Compositor disconnected");
    HostedOutputMailbox idle;
    idle.admit();
    idle.invalidate("Private output control was withdrawn");
    assert(idle.authorityLost(t)); // no pending command required
    idle.admit();
    assert(idle.authorityLost(t) && !idle.available());
    HostedOutputMailbox known;
    known.admit();
    auto knownId=known.submit(create,t); assert(known.take(t));
    known.reply(knownId,{false,{},"Known refusal"},t);
    known.cancel(knownId);
    assert(!known.authorityLost(t) && known.available());
    auto completed=known.submit(create,t); assert(known.take(t));
    known.reply(completed,{true,"HEADLESS-3",{}},t);
    assert(known.confirm(completed,[]{},t) && !known.authorityLost(t));
    known.cancel(completed); // success not collected by cancelled caller
    assert(known.authorityLost(t) && !known.available());
    // Actual pointer gate callbacks count what would reach the Wire. A
    // queued or sent mutation must prevent stale-focus movement/clicks,
    // but release a button the compositor received before it began.
    HostedOutputMailbox input;
    unsigned motions=0,presses=0,releases=0,scrolls=0;
    auto move=[&]{++motions;};
    auto press=[&]{++presses;};
    auto release=[&]{++releases;};
    auto scroll=[&]{++scrolls;};
    constexpr uint32_t left=0x110,right=0x111;
    assert(!input.pointerMotion(move,t) && !input.pointerButton(left,true,press,t));
    assert(input.pointerEpoch()==0);
    input.admit();
    const auto firstEpoch=input.pointerEpoch();
    assert(firstEpoch!=0);
    assert(input.pointerMotionForEpoch(firstEpoch,move,t));
    assert(input.pointerButton(left,true,press,t) && presses==1);
    assert(!input.pointerButton(left,true,press,t)); // no duplicate press
    assert(input.pointerScroll(scroll,t) && scrolls==1);
    auto mutation=input.submit(configure,t);
    assert(mutation && input.pointerEpoch()==0);
    assert(!input.pointerMotion(move,t) && !input.pointerMotionForEpoch(firstEpoch,move,t));
    assert(!input.pointerScroll(scroll,t) && !input.pointerButton(right,true,press,t));
    assert(input.pointerButton(left,false,release,t) && releases==1);
    assert(!input.pointerButton(left,false,release,t) && !input.pointerButton(right,false,release,t));
    assert(input.take(t));
    input.reply(mutation,{true,"HEADLESS-2",{}},t);
    assert(!input.pointerMotion(move,t) && !input.pointerButton(left,true,press,t));
    assert(input.confirm(mutation,[]{},t));
    assert(input.poll(mutation,t)->success);
    const auto newEpoch=input.pointerEpoch();
    assert(newEpoch && newEpoch!=firstEpoch);
    assert(!input.pointerButton(left,true,press,t)); // no motion since the mutation
    assert(!input.pointerMotionForEpoch(firstEpoch,move,t));
    assert(!input.pointerMotionForEpoch(0,move,t)); // never fall back to unnamed whole-layout motion
    assert(!input.pointerButton(left,true,press,t) && !input.pointerScroll(scroll,t));
    assert(input.pointerMotionForEpoch(newEpoch,move,t) && motions==2);
    assert(input.pointerButton(left,true,press,t) && presses==2);
    // A failed named lookup disarms presses without swallowing held releases.
    input.disarmPointer();
    assert(!input.pointerButton(right,true,press,t));
    assert(input.pointerButton(left,false,release,t) && releases==2);
    assert(input.pointerMotion(move,t)); // fresh relative motion also safely rearms
    assert(input.pointerButton(left,true,press,t) && input.pointerButton(right,true,press,t));
    mutation=input.submit(remove,t);
    assert(input.take(t));
    assert(!input.pointerMotionForEpoch(newEpoch,move,t+4s));
    assert(!input.available() && !input.pointerScroll(scroll,t+4s));
    assert(input.pointerButton(left,false,release,t+4s) && input.pointerButton(right,false,release,t+4s));
    assert(!input.pointerButton(left,true,press,t+4s) && releases==4 && presses==4);
    assert(!input.poll(mutation,t+4s)->success);

    HostedOutputMailbox reconnect; reconnect.admit();
    assert(reconnect.pointerEpoch()!=newEpoch && !reconnect.pointerMotionForEpoch(newEpoch,move,t));
    assert(!reconnect.pointerButton(left,true,press,t));
    assert(reconnect.pointerMotionForEpoch(reconnect.pointerEpoch(),move,t));
    assert(reconnect.pointerButton(left,true,press,t));
    reconnect.invalidate("Private output control withdrawn");
    assert(!reconnect.pointerMotion(move,t) && !reconnect.pointerScroll(scroll,t));
    assert(reconnect.pointerButton(left,false,release,t));
    assert(!reconnect.pointerButton(left,true,press,t));

    std::cout<<"hosted output mailbox: all bounded transaction and pointer admission checks passed\n";
}
