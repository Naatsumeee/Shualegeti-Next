package top.naatsumeee.shua.next.plugin

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import top.naatsumeee.shua.next.contract.DomainEvent
import top.naatsumeee.shua.next.contract.DomainEventBus

class DefaultDomainEventBus : DomainEventBus {
    private val _events = MutableSharedFlow<DomainEvent>(extraBufferCapacity = 64)
    override val events: Flow<DomainEvent> = _events.asSharedFlow()

    override suspend fun publish(event: DomainEvent) {
        _events.emit(event)
    }
}
