package org.example.test.dbreplicationtest.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.test.dbreplicationtest.entity.Category;
import org.example.test.dbreplicationtest.repository.CategoryRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CategoryService {
    private final CategoryRepository categoryRepository;

    @Transactional(readOnly = true)
    public long count() {
        return categoryRepository.count();
    }

    @Transactional(readOnly = true)
    public List<Long> findIds(int limit) {
        return categoryRepository.findIds(PageRequest.of(0, limit));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveBatch(List<Category> categories) {
        categoryRepository.saveAll(categories);
    }
}
