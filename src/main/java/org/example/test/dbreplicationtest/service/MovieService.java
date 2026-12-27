package org.example.test.dbreplicationtest.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.test.dbreplicationtest.entity.Movie;
import org.example.test.dbreplicationtest.repository.CategoryRepository;
import org.example.test.dbreplicationtest.repository.MovieRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MovieService {
    private final MovieRepository movieRepository;
    private final CategoryRepository categoryRepository;

    @Transactional(readOnly = true)
    public long count() {
        return movieRepository.count();
    }

    @Transactional(readOnly = true)
    public List<Long> findIds(int limit) {
        return movieRepository.findIds(PageRequest.of(0, limit));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveBatch(List<Long> categoryIds) {
        List<Movie> movies = categoryIds.stream()
                .map(id -> new Movie(categoryRepository.getReferenceById(id), "movie-" + id))
                .toList();
        movieRepository.saveAll(movies);
    }
}
