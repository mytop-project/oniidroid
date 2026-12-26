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
    assert(!m.available() && m.submit(create,t)==0);
    m.admit();
    auto invalid=create;invalid.scale120=29;
    assert(m.submit(invalid,t)==0);
    invalid=create;invalid.width=50000;
    assert(m.submit(invalid,t)==0);
    assert(m.submit({HostedOutputOp::Configure,"",800,600,0,0,120,0},t)==0);
    auto first=m.submit(create,t);
    assert(first && m.submit(configure,t)==0 && m.pending());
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
    assert(!m.available() && !m.poll(second,t)->success);

    HostedOutputMailbox n; n.admit();
    auto queued=n.submit(create,t);
    assert(queued && n.waitMs(t)==4000 && n.waitMs(t+3999ms)==1);
    assert(!n.take(t+4s));
    assert(n.available() && !n.poll(queued,t+4s)->success);
    auto sent=n.submit(create,t+4s); assert(sent && n.take(t+4s));
    assert(n.waitMs(t+8s)==-1 && !n.available());
    n.reply(sent,{true,"HEADLESS-9",{}},t+8s); // late success cannot revive timed-out output state
    assert(!n.poll(sent,t+8s)->success && n.submit(create,t+8s)==0);

    HostedOutputMailbox other;other.admit();
    auto id=other.submit(remove,t);
    assert(id>sent && other.take(t));
    other.reply(id,{false,"HEADLESS-2","At least one output must stay enabled"},t);
    result=other.poll(id,t);
    assert(result && !result->success && other.available());
    auto cancel=other.submit(remove,t);
    other.cancel(cancel); // queued, never sent
    assert(other.available() && !other.take(t));
    cancel=other.submit(remove,t);
    assert(other.take(t));
    other.cancel(cancel); // sent, remote result ambiguous
    assert(!other.available());
    assert(other.poll(cancel,t)->success==false);
    HostedOutputMailbox gone;gone.admit();
    auto goneId=gone.submit(create,t);assert(gone.take(t));
    gone.invalidate("Compositor disconnected");
    assert(!gone.available() && gone.poll(goneId,t)->reason=="Compositor disconnected");
    std::cout<<"hosted output mailbox: all bounded transaction checks passed\n";
}
