package com.menujpa.services;
import com.menujpa.entities.Base;
import com.menujpa.repositories.BaseRepository;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.io.Serializable;
import java.util.List;
import java.util.Optional;
public abstract class BaseServiceImpl<E extends Base, ID extends Serializable> implements BaseService<E, ID> {
    protected BaseRepository<E, ID> baseRepository;
    public BaseServiceImpl(BaseRepository<E, ID> baseRepository) { this.baseRepository = baseRepository; }
    @Override @Transactional
    public List<E> findAll() throws Exception {
        return baseRepository.findAll();
    }
    @Override @Transactional
    public Page<E> findAll(Pageable pageable) throws Exception {
        return baseRepository.findAll(pageable);
    }
    @Override @Transactional
    public E findById(ID id) throws Exception {
        Optional<E> entity = baseRepository.findById(id);
        return entity.orElseThrow(() -> new ReglaNegocioException("Entidad no encontrada con id: " + id));
    }
    @Override @Transactional
    public E save(E entity) throws Exception {
        return baseRepository.save(entity);
    }
    @Override @Transactional
    public E update(ID id, E entity) throws Exception {
        baseRepository.findById(id).orElseThrow(() -> new ReglaNegocioException("Entidad no encontrada con id: " + id));
        // El id de la URL manda siempre: si el body no lo trae (o trae uno distinto),
        // guardar la entidad tal cual la crearia como fila nueva en vez de actualizar esta.
        entity.setId((Long) id);
        return baseRepository.save(entity);
    }
    @Override @Transactional
    public boolean delete(ID id) throws Exception {
        if (baseRepository.existsById(id)) { baseRepository.deleteById(id); return true; }
        else throw new ReglaNegocioException("Entidad no encontrada con id: " + id);
    }
}
