package ru.practicum.explorewithme.compilations.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.explorewithme.compilations.dto.CompilationDto;
import ru.practicum.explorewithme.compilations.dto.NewCompilationDto;
import ru.practicum.explorewithme.compilations.dto.UpdateCompilationRequest;
import ru.practicum.explorewithme.compilations.entity.Compilation;
import ru.practicum.explorewithme.compilations.entity.CompilationEvent;
import ru.practicum.explorewithme.compilations.exception.CompilationNotFoundException;
import ru.practicum.explorewithme.compilations.feign.CompilationEventClient;
import ru.practicum.explorewithme.compilations.feign.dto.CompilationEventDto;
import ru.practicum.explorewithme.compilations.mapper.CompilationMapper;
import ru.practicum.explorewithme.compilations.repository.CompilationRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CompilationsServiceImpl implements CompilationsService {
    private final CompilationRepository compilationRepository;
    private final CompilationEventClient compilationEventClient;

    @Override
    @Transactional
    public CompilationDto createCompilation(NewCompilationDto body) {
        log.debug("Инициировано сохранение подборки. Тело запроса: {}", body);
        List<CompilationEventDto> events = getEvents(body.getEvents());
        log.debug("Найдено {} событий", events.size());
        Compilation compilation = CompilationMapper.toCompilation(body);
        linkEvents(compilation, events);
        Compilation result = compilationRepository.save(compilation);
        log.debug("Подборка {} сохранена", compilation);
        return buildDto(result, events);
    }

    private List<CompilationEventDto> getEvents(List<Long> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return List.of();
        }
        return compilationEventClient.getEventsByIds(eventIds);
    }

    private void linkEvents(Compilation compilation, List<CompilationEventDto> events) {
        List<CompilationEvent> compilationEvents = compilation.getEvents();
        compilationEvents.clear();
        events.forEach(event -> {
                    CompilationEvent compilationEvent = CompilationEvent.builder()
                            .compilation(compilation)
                            .eventId(event.getId())
                            .build();
                    compilationEvents.add(compilationEvent);
                }
        );
    }

    private CompilationDto buildDto(Compilation compilation, List<CompilationEventDto> events) {
        CompilationDto compilationDto = CompilationMapper.toCompilationDto(compilation);
        List<Long> eventIds = compilation.getEvents().stream()
                .map(CompilationEvent::getEventId)
                .toList();
        if (eventIds.isEmpty()) {
            return compilationDto;
        }
        compilationDto.setEvents(events);
        return compilationDto;
    }

    @Override
    @Transactional
    public void deleteCompilation(long compId) {
        log.debug("Инициировано удаление подборки с id={}", compId);
        checkCompilationExistence(compId);
        compilationRepository.deleteById(compId);
        log.debug("Подборка с id={} удалена", compId);
    }

    private void checkCompilationExistence(long compId) {
        if (!compilationRepository.existsById(compId)) {
            throw new CompilationNotFoundException(compId);
        }
    }

    @Override
    @Transactional
    public CompilationDto updateCompilation(long compId, UpdateCompilationRequest body) {
        log.debug("Инициировано обновление сборки с id={}. Тело запроса: {}", compId, body);
        Compilation compilation = findCompilation(compId);
        log.debug("Подборка найдена: {}", compilation);
        List<CompilationEventDto> events;
        List<Long> eventIdsUpdate = body.getEvents();
        if (eventIdsUpdate == null) {
            events = getEventsOf(compilation);
        } else {
            events = getEvents(eventIdsUpdate);
            linkEvents(compilation, events);
        }
        Compilation update = updateCompilationData(compilation, body);
        log.debug("Создано обновление подборки: {}", update);
        Compilation result = compilationRepository.save(update);
        log.debug("Обновление {} сохранено", update);
        return buildDto(result, events);
    }

    private Compilation findCompilation(long compId) {
        return compilationRepository.findById(compId)
                .orElseThrow(() -> new CompilationNotFoundException(compId));
    }

    private List<CompilationEventDto> getEventsOf(Compilation compilation) {
        return getEvents(
                compilation.getEvents().stream()
                        .map(CompilationEvent::getEventId)
                        .toList()
        );
    }

    private Compilation updateCompilationData(Compilation compilation, UpdateCompilationRequest update) {
        Boolean pinnedUpdate = update.getPinned();
        if (pinnedUpdate != null) {
            compilation.setPinned(pinnedUpdate);
        }
        String titleUpdate = update.getTitle();
        if (titleUpdate != null) {
            compilation.setTitle(titleUpdate);
        }
        return compilation;
    }

    @Override
    public List<CompilationDto> getCompilations(Boolean pinned, int from, int size) {
        log.debug("Инициировано получение подборок с параметрами pinned={}, from={} и size={}", pinned, from, size);
        List<Compilation> result = compilationRepository.findWithOffset(pinned, from, size);
        log.debug("Найдено {} подборок", result.size());
        Map<Compilation, List<CompilationEventDto>> compilationsEvents = getCompilationsEvents(result);
        return result.stream()
                .map(compilation -> buildDto(compilation, compilationsEvents.get(compilation)))
                .toList();
    }

    private Map<Compilation, List<CompilationEventDto>> getCompilationsEvents(List<Compilation> compilations) {
        List<Long> allEventIds = compilations.stream()
                .flatMap(compilation -> compilation.getEvents().stream())
                .map(CompilationEvent::getEventId)
                .distinct()
                .toList();

        if (allEventIds.isEmpty()) {
            return Map.of();
        }

        Map<Long, CompilationEventDto> eventsById = getEvents(allEventIds).stream()
                .collect(Collectors.toMap(CompilationEventDto::getId, Function.identity()));

        return compilations.stream()
                .collect(Collectors.toMap(
                        Function.identity(),
                        compilation -> compilation.getEvents().stream()
                                .map(CompilationEvent::getEventId)
                                .map(eventsById::get)
                                .filter(Objects::nonNull)
                                .toList()
                ));
    }

    @Override
    public CompilationDto getCompilation(long compId) {
        log.debug("Инициировано получение подборки с id={}", compId);
        Compilation result = findCompilation(compId);
        List<CompilationEventDto> events = getEventsOf(result);
        log.debug("Найдена подборка {}", result);
        return buildDto(result, events);
    }
}
